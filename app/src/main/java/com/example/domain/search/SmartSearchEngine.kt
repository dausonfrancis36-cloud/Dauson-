package com.example.domain.search

import com.example.data.sms.ContactsDataSource
import com.example.domain.model.AttachmentKind
import com.example.domain.model.ContactInfo
import com.example.domain.model.ConversationKeyHelper
import com.example.domain.model.ConversationManagementPrefs
import com.example.domain.model.MessageAttachment
import com.example.domain.model.MessageProtocol
import com.example.domain.model.MessageType
import com.example.domain.model.SearchAttachmentFilter
import com.example.domain.model.SearchCriteria
import com.example.domain.model.SearchDateFilter
import com.example.domain.model.SearchMatchField
import com.example.domain.model.SearchProtocolFilter
import com.example.domain.model.SearchSortOrder
import com.example.domain.model.SmartSearchOutput
import com.example.domain.model.SmartSearchResult
import com.example.domain.model.SmsMessage
import java.util.Calendar
import java.util.Locale

object SmartSearchEngine {

    private const val DAY_MILLIS = 24L * 60L * 60L * 1000L
    private const val MAX_RESULTS = 250

    private data class CandidateMatch(
        val msg: SmsMessage,
        val contact: ContactInfo?,
        val resolvedContactName: String?,
        val formattedAddr: String,
        val threadKey: String,
        val matchOutcome: MatchEvaluation,
        val isUnread: Boolean
    )

    fun search(
        messages: List<SmsMessage>,
        contacts: List<ContactInfo>,
        criteria: SearchCriteria,
        nowMillis: Long = System.currentTimeMillis(),
        conversationManagement: ConversationManagementPrefs = ConversationManagementPrefs()
    ): SmartSearchOutput {
        if (!criteria.isActive) {
            return SmartSearchOutput()
        }

        val contactMap = HashMap<String, ContactInfo>(contacts.size * 3)
        for (contact in contacts) {
            val keys = buildList {
                if (contact.normalizedNumber.isNotBlank()) add(contact.normalizedNumber)
                val canonicalKey = ContactsDataSource.normalizePhoneKey(contact.phoneNumber)
                if (canonicalKey.isNotBlank()) add(canonicalKey)
                val normalizedCanonical = ContactsDataSource.normalizePhoneKey(contact.normalizedNumber)
                if (normalizedCanonical.isNotBlank()) add(normalizedCanonical)
            }.distinct()
            for (k in keys) {
                val existing = contactMap[k]
                val contactHasName = ContactsDataSource.isActualContactName(contact.displayName, k)
                val existingHasName = existing != null &&
                    ContactsDataSource.isActualContactName(existing.displayName, k)
                if (existing == null || (!existingHasName && contactHasName)) {
                    contactMap[k] = contact
                }
            }
        }

        val rawQuery = criteria.trimmedQuery
        val queryTokens = rawQuery
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }
        val normalizedQueryPhrase = queryTokens.joinToString(" ")
        val queryDigits = rawQuery.filter { it.isDigit() }
        val dateBounds = resolveDateBounds(criteria, nowMillis)

        // Deduplicate persisted vs pending local messages newest-first so latest-message unread & person-only dedup stay accurate
        val seenMessageIds = HashSet<String>(messages.size)
        val orderedMessages = messages
            .asSequence()
            .filter { it.type != MessageType.DRAFT }
            .sortedByDescending { it.timestamp }
            .filter { msg ->
                val identity = msg.localTag?.takeIf { it.isNotBlank() }
                    ?: "${msg.protocol.name}_${msg.id}"
                seenMessageIds.add(identity)
            }
            .toList()

        val candidates = mutableListOf<CandidateMatch>()
        val contactOnlyThreadsSeen = HashSet<String>()
        val threadsWithDirectMatch = HashSet<String>()
        val latestSeenConversationKeys = HashSet<String>()

        for (msg in orderedMessages) {
            if (!matchesProtocol(msg.protocol, criteria.protocolFilter)) continue
            if (!matchesDateRange(msg.timestamp, dateBounds)) continue
            if (!matchesAttachmentFilter(msg, criteria.attachmentFilter)) continue

            val normalizedAddr = ContactsDataSource.normalizePhoneKey(msg.address)
            val contact = contactMap[normalizedAddr]
            val formattedAddr = ContactsDataSource.formatDisplayNumber(msg.address)
            val threadKey = if (msg.threadId > 0L) "t_${msg.threadId}" else "a_$normalizedAddr"
            val convKey = ConversationKeyHelper.keyFor(msg.address, msg.threadId)
            val isLatestInConversation = latestSeenConversationKeys.add(convKey)

            val resolvedContactName = contact?.displayName?.takeIf {
                ContactsDataSource.isActualContactName(it, normalizedAddr)
            }
            val matchOutcome = if (rawQuery.isEmpty()) {
                MatchEvaluation(SearchMatchField.FILTER_ONLY, score = 10, matchedAttachmentLabel = firstAttachmentLabel(msg))
            } else {
                evaluateQueryMatch(
                    msg = msg,
                    contactName = resolvedContactName,
                    formattedAddress = formattedAddr,
                    rawQuery = rawQuery,
                    normalizedQueryPhrase = normalizedQueryPhrase,
                    queryTokens = queryTokens,
                    queryDigits = queryDigits
                )
            } ?: continue

            val isPersonOnlyMatch = matchOutcome.field == SearchMatchField.CONTACT_NAME ||
                matchOutcome.field == SearchMatchField.PHONE_NUMBER

            if (isPersonOnlyMatch && !criteria.hasActiveFilters) {
                // Keep one representative (latest) hit per conversation for contact-name / phone-number queries
                // to avoid flooding results with every message from that contact.
                if (!contactOnlyThreadsSeen.add(threadKey)) continue
            } else if (!isPersonOnlyMatch) {
                threadsWithDirectMatch.add(threadKey)
            }

            val readUntil = conversationManagement.localReadUntilByKey[convKey] ?: 0L
            val isCarrierUnread = !msg.isRead && !msg.type.isOutgoing && msg.timestamp > readUntil
            val isManualUnread = isLatestInConversation && convKey in conversationManagement.manualUnreadKeys
            val isUnread = isCarrierUnread || isManualUnread

            candidates.add(
                CandidateMatch(
                    msg = msg,
                    contact = contact,
                    resolvedContactName = resolvedContactName,
                    formattedAddr = formattedAddr,
                    threadKey = threadKey,
                    matchOutcome = matchOutcome,
                    isUnread = isUnread
                )
            )
        }

        // Remove redundant contact-only row if that same thread already has a message/attachment hit for the query
        val deduplicatedCandidates = if (rawQuery.isNotEmpty() && threadsWithDirectMatch.isNotEmpty()) {
            candidates.filterNot { item ->
                val isPersonOnly = item.matchOutcome.field == SearchMatchField.CONTACT_NAME ||
                    item.matchOutcome.field == SearchMatchField.PHONE_NUMBER
                isPersonOnly && item.threadKey in threadsWithDirectMatch
            }
        } else {
            candidates
        }

        val sortedCandidates = when (criteria.sortOrder) {
            SearchSortOrder.NEWEST_FIRST -> deduplicatedCandidates.sortedByDescending { it.msg.timestamp }
            SearchSortOrder.OLDEST_FIRST -> deduplicatedCandidates.sortedBy { it.msg.timestamp }
        }

        val finalResults = sortedCandidates.take(MAX_RESULTS).map { candidate ->
            val msg = candidate.msg
            val preview = buildSnippet(
                body = msg.body,
                attachments = msg.attachments,
                query = rawQuery,
                queryTokens = queryTokens
            )
            val uniqueKey = "${msg.protocol.name}_${msg.id}_${msg.localTag.orEmpty()}"
            SmartSearchResult(
                uniqueKey = uniqueKey,
                messageId = msg.id,
                localTag = msg.localTag,
                threadId = msg.threadId,
                address = msg.address,
                formattedAddress = candidate.formattedAddr,
                contactName = candidate.resolvedContactName,
                contactPhotoUri = if (candidate.resolvedContactName != null) candidate.contact?.photoUri else null,
                body = msg.body,
                previewText = preview,
                timestamp = msg.timestamp,
                protocol = msg.protocol,
                isOutgoing = msg.type.isOutgoing,
                attachments = msg.attachments,
                matchField = candidate.matchOutcome.field,
                matchedAttachmentLabel = candidate.matchOutcome.matchedAttachmentLabel,
                isUnread = candidate.isUnread
            )
        }

        val matchingContacts = if (rawQuery.isNotEmpty() && !criteria.hasActiveFilters) {
            val representedKeys = deduplicatedCandidates.map {
                ContactsDataSource.normalizePhoneKey(it.msg.address)
            }.toSet()
            contacts.filter { c ->
                val cKey = ContactsDataSource.normalizePhoneKey(c.phoneNumber)
                val normKey = ContactsDataSource.normalizePhoneKey(c.normalizedNumber)
                cKey !in representedKeys &&
                    normKey !in representedKeys &&
                    c.normalizedNumber !in representedKeys &&
                    ContactsDataSource.matchesContactQuery(c, rawQuery)
            }.take(10)
        } else {
            emptyList()
        }

        return SmartSearchOutput(
            results = finalResults,
            matchingContacts = matchingContacts
        )
    }

    fun findHighlightRanges(text: String, query: String): List<IntRange> {
        val clean = query.trim()
        if (text.isEmpty() || clean.isEmpty()) return emptyList()

        val ranges = mutableListOf<IntRange>()
        val lowerText = text.lowercase(Locale.ROOT)
        val lowerPhrase = clean.lowercase(Locale.ROOT)

        var start = 0
        while (start < lowerText.length) {
            val idx = lowerText.indexOf(lowerPhrase, start)
            if (idx < 0) break
            ranges.add(idx until (idx + lowerPhrase.length))
            start = idx + lowerPhrase.length.coerceAtLeast(1)
        }

        if (ranges.isEmpty()) {
            val tokens = clean.split(Regex("\\s+")).filter { it.length >= 2 }.distinct()
            for (token in tokens) {
                val lowerTok = token.lowercase(Locale.ROOT)
                var pos = 0
                while (pos < lowerText.length) {
                    val idx = lowerText.indexOf(lowerTok, pos)
                    if (idx < 0) break
                    ranges.add(idx until (idx + lowerTok.length))
                    pos = idx + lowerTok.length.coerceAtLeast(1)
                }
            }
        }

        return mergeOverlappingRanges(ranges)
    }

    private fun mergeOverlappingRanges(input: List<IntRange>): List<IntRange> {
        if (input.size <= 1) return input
        val sorted = input.sortedBy { it.first }
        val merged = mutableListOf<IntRange>()
        var current = sorted.first()
        for (i in 1 until sorted.size) {
            val next = sorted[i]
            if (next.first <= current.last + 1) {
                current = current.first..maxOf(current.last, next.last)
            } else {
                merged.add(current)
                current = next
            }
        }
        merged.add(current)
        return merged
    }

    private fun matchesProtocol(protocol: MessageProtocol, filter: SearchProtocolFilter): Boolean =
        when (filter) {
            SearchProtocolFilter.ALL -> true
            SearchProtocolFilter.SMS_ONLY -> protocol == MessageProtocol.SMS
            SearchProtocolFilter.MMS_ONLY -> protocol == MessageProtocol.MMS
        }

    private fun resolveDateBounds(criteria: SearchCriteria, nowMillis: Long): LongRange? {
        return when (criteria.dateFilter) {
            SearchDateFilter.ANY_TIME -> null
            SearchDateFilter.TODAY -> {
                val cal = Calendar.getInstance().apply {
                    timeInMillis = nowMillis
                    set(Calendar.HOUR_OF_DAY, 0)
                    set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }
                cal.timeInMillis..nowMillis.coerceAtLeast(cal.timeInMillis + DAY_MILLIS - 1L)
            }
            SearchDateFilter.LAST_7_DAYS -> (nowMillis - 7L * DAY_MILLIS)..Long.MAX_VALUE
            SearchDateFilter.LAST_30_DAYS -> (nowMillis - 30L * DAY_MILLIS)..Long.MAX_VALUE
            SearchDateFilter.CUSTOM_RANGE -> {
                val rawStart = criteria.customStartMillis ?: return null
                val rawEnd = criteria.customEndMillis
                if (rawEnd == null) {
                    rawStart..Long.MAX_VALUE
                } else {
                    // Normalize ordering before expanding the end calendar day to end-of-day
                    val low = minOf(rawStart, rawEnd)
                    val high = maxOf(rawStart, rawEnd) + DAY_MILLIS - 1L
                    low..high
                }
            }
        }
    }

    private fun matchesDateRange(timestamp: Long, bounds: LongRange?): Boolean {
        return bounds == null || timestamp in bounds
    }

    private fun matchesAttachmentFilter(
        msg: SmsMessage,
        filter: SearchAttachmentFilter
    ): Boolean {
        if (filter == SearchAttachmentFilter.ANY_MESSAGE) return true
        val atts = msg.attachments
        return when (filter) {
            SearchAttachmentFilter.ANY_MESSAGE -> true
            SearchAttachmentFilter.WITH_ATTACHMENTS -> atts.isNotEmpty()
            SearchAttachmentFilter.PHOTO -> atts.any { it.kind == AttachmentKind.IMAGE }
            SearchAttachmentFilter.VIDEO -> atts.any { it.kind == AttachmentKind.VIDEO }
            SearchAttachmentFilter.AUDIO -> atts.any { it.kind == AttachmentKind.AUDIO }
            SearchAttachmentFilter.DOCUMENT -> atts.any {
                it.kind == AttachmentKind.DOCUMENT ||
                    it.displayName.endsWith(".pdf", ignoreCase = true) ||
                    it.displayName.endsWith(".doc", ignoreCase = true) ||
                    it.displayName.endsWith(".docx", ignoreCase = true) ||
                    it.displayName.endsWith(".txt", ignoreCase = true)
            }
            SearchAttachmentFilter.VCARD -> atts.any { it.kind == AttachmentKind.VCARD }
            SearchAttachmentFilter.LOCATION -> atts.any { it.kind == AttachmentKind.LOCATION } ||
                msg.body.contains("maps.google.com/?q=", ignoreCase = true)
        }
    }

    private data class MatchEvaluation(
        val field: SearchMatchField,
        val score: Int,
        val matchedAttachmentLabel: String? = null
    )

    private fun evaluateQueryMatch(
        msg: SmsMessage,
        contactName: String?,
        formattedAddress: String,
        rawQuery: String,
        normalizedQueryPhrase: String,
        queryTokens: List<String>,
        queryDigits: String
    ): MatchEvaluation? {
        val normalizedBody = msg.body.replace(Regex("\\s+"), " ").trim()
        val bodyMatchesPhrase = msg.body.contains(rawQuery, ignoreCase = true) ||
            (normalizedQueryPhrase.isNotEmpty() && normalizedBody.contains(normalizedQueryPhrase, ignoreCase = true))
        val bodyMatchesAllTokens = !bodyMatchesPhrase &&
            queryTokens.size > 1 &&
            queryTokens.all { tok -> msg.body.contains(tok, ignoreCase = true) }

        if (bodyMatchesPhrase || bodyMatchesAllTokens) {
            return MatchEvaluation(
                field = SearchMatchField.MESSAGE_TEXT,
                score = if (bodyMatchesPhrase) 100 else 80,
                matchedAttachmentLabel = firstAttachmentLabel(msg)
            )
        }

        val matchingAttachment = msg.attachments.firstOrNull { att ->
            att.displayName.contains(rawQuery, ignoreCase = true) ||
                att.kind.label.contains(rawQuery, ignoreCase = true) ||
                att.mimeType.contains(rawQuery, ignoreCase = true)
        }
        if (matchingAttachment != null) {
            return MatchEvaluation(
                field = SearchMatchField.ATTACHMENT,
                score = 70,
                matchedAttachmentLabel = matchingAttachment.displayName
            )
        }

        if (!contactName.isNullOrBlank() && (
                contactName.contains(rawQuery, ignoreCase = true) ||
                    (queryTokens.size > 1 && queryTokens.all { contactName.contains(it, ignoreCase = true) })
                )
        ) {
            return MatchEvaluation(
                field = SearchMatchField.CONTACT_NAME,
                score = 60,
                matchedAttachmentLabel = firstAttachmentLabel(msg)
            )
        }

        val addressDigits = msg.address.filter { it.isDigit() }
        val normalizedAddr = ContactsDataSource.normalizePhoneKey(msg.address)
        val normalizedQueryKey = if (queryDigits.length >= 6) {
            ContactsDataSource.normalizePhoneKey(rawQuery)
        } else {
            ""
        }
        if (msg.address.contains(rawQuery, ignoreCase = true) ||
            formattedAddress.contains(rawQuery, ignoreCase = true) ||
            (queryDigits.length >= 2 && (addressDigits.contains(queryDigits) || normalizedAddr.contains(queryDigits))) ||
            (queryDigits.startsWith("0") && queryDigits.length >= 3 && normalizedAddr.contains(queryDigits.substring(1))) ||
            (normalizedQueryKey.isNotBlank() && normalizedQueryKey == normalizedAddr)
        ) {
            return MatchEvaluation(
                field = SearchMatchField.PHONE_NUMBER,
                score = 50,
                matchedAttachmentLabel = firstAttachmentLabel(msg)
            )
        }

        return null
    }

    private fun firstAttachmentLabel(msg: SmsMessage): String? {
        val first = msg.attachments.firstOrNull() ?: return null
        return if (msg.attachments.size > 1) {
            "${first.kind.label} (+${msg.attachments.size - 1})"
        } else {
            first.kind.label
        }
    }

    private fun buildSnippet(
        body: String,
        attachments: List<MessageAttachment>,
        query: String,
        queryTokens: List<String> = emptyList()
    ): String {
        val trimmed = body.trim().replace(Regex("\\s+"), " ")
        if (trimmed.isBlank()) {
            val att = attachments.firstOrNull()
            return if (att != null) {
                "${att.kind.label}: ${att.displayName}"
            } else {
                "(No text)"
            }
        }
        if (trimmed.length <= 120 || query.isBlank()) {
            return trimmed
        }
        val phrase = if (queryTokens.isNotEmpty()) queryTokens.joinToString(" ") else query
        var idx = trimmed.indexOf(phrase, ignoreCase = true)
        if (idx < 0 && queryTokens.isNotEmpty()) {
            idx = queryTokens
                .filter { it.length >= 2 }
                .mapNotNull { tok -> trimmed.indexOf(tok, ignoreCase = true).takeIf { it >= 0 } }
                .minOrNull() ?: -1
        }
        if (idx <= 30) {
            return trimmed.take(120) + "…"
        }
        val start = (idx - 35).coerceAtLeast(0)
        val end = (start + 120).coerceAtMost(trimmed.length)
        val prefix = if (start > 0) "…" else ""
        val suffix = if (end < trimmed.length) "…" else ""
        return prefix + trimmed.substring(start, end) + suffix
    }
}
