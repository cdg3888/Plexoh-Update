package com.cdgapp.plexoh.data.shield

import com.cdgapp.plexoh.domain.model.ShieldResourceType
import java.net.URI
import java.util.Locale

internal data class RuleOptions(
    val flags: Int = 0,
    val includeDomains: Set<String>? = null,
    val excludeDomains: Set<String>? = null
) {
    val isPopup: Boolean get() = (flags and FLAG_POPUP) != 0
    val hasNetworkConstraints: Boolean
        get() = (flags and NETWORK_CONSTRAINT_MASK) != 0 ||
            !includeDomains.isNullOrEmpty() ||
            !excludeDomains.isNullOrEmpty()

    val isPopupOnly: Boolean
        get() = isPopup && !hasNetworkConstraints && (flags and FLAG_DOCUMENT) == 0

    fun matches(
        isThirdParty: Boolean,
        resourceType: ShieldResourceType,
        pageHost: String?
    ): Boolean {
        if ((flags and FLAG_THIRD_PARTY) != 0 && !isThirdParty) return false
        if ((flags and FLAG_FIRST_PARTY) != 0 && isThirdParty) return false

        val positiveTypeMask = flags and POSITIVE_TYPE_MASK
        if (positiveTypeMask != 0) {
            val resFlag = resourceTypeFlag(resourceType)
            if (resFlag == 0 || (positiveTypeMask and resFlag) == 0) return false
        }

        val negatedTypeMask = flags and NEGATED_TYPE_MASK
        if (negatedTypeMask != 0) {
            when (resourceType) {
                ShieldResourceType.SCRIPT -> if ((negatedTypeMask and FLAG_NOT_SCRIPT) != 0) return false
                ShieldResourceType.IMAGE -> if ((negatedTypeMask and FLAG_NOT_IMAGE) != 0) return false
                ShieldResourceType.SUBDOCUMENT -> if ((negatedTypeMask and FLAG_NOT_SUBDOCUMENT) != 0) return false
                ShieldResourceType.XMLHTTPREQUEST -> if ((negatedTypeMask and FLAG_NOT_XHR) != 0) return false
                ShieldResourceType.STYLESHEET -> if ((negatedTypeMask and FLAG_NOT_STYLESHEET) != 0) return false
                ShieldResourceType.FONT -> if ((negatedTypeMask and FLAG_NOT_FONT) != 0) return false
                ShieldResourceType.MEDIA -> if ((negatedTypeMask and FLAG_NOT_MEDIA) != 0) return false
                ShieldResourceType.PING -> if ((negatedTypeMask and FLAG_NOT_PING) != 0) return false
                ShieldResourceType.WEBSOCKET -> if ((negatedTypeMask and FLAG_NOT_WEBSOCKET) != 0) return false
                ShieldResourceType.DOCUMENT,
                ShieldResourceType.OTHER -> Unit
            }
        }

        val cleanPageHost = pageHost?.lowercase(Locale.US)?.removePrefix("www.")
        if (!excludeDomains.isNullOrEmpty() && cleanPageHost != null && matchesAnyDomain(cleanPageHost, excludeDomains)) {
            return false
        }
        if (!includeDomains.isNullOrEmpty()) {
            if (cleanPageHost == null || !matchesAnyDomain(cleanPageHost, includeDomains)) {
                return false
            }
        }
        return true
    }

    private fun matchesAnyDomain(host: String, domains: Set<String>): Boolean {
        var candidate = host
        while (true) {
            if (candidate in domains) return true
            val dotIndex = candidate.indexOf('.')
            if (dotIndex < 0 || dotIndex + 1 >= candidate.length) break
            candidate = candidate.substring(dotIndex + 1)
        }
        return false
    }

    companion object {
        const val FLAG_THIRD_PARTY = 1 shl 0
        const val FLAG_FIRST_PARTY = 1 shl 1
        const val FLAG_SCRIPT = 1 shl 2
        const val FLAG_IMAGE = 1 shl 3
        const val FLAG_SUBDOCUMENT = 1 shl 4
        const val FLAG_XHR = 1 shl 5
        const val FLAG_NOT_SCRIPT = 1 shl 6
        const val FLAG_NOT_IMAGE = 1 shl 7
        const val FLAG_NOT_SUBDOCUMENT = 1 shl 8
        const val FLAG_NOT_XHR = 1 shl 9
        const val FLAG_POPUP = 1 shl 10
        const val FLAG_DOCUMENT = 1 shl 11
        const val FLAG_STYLESHEET = 1 shl 12
        const val FLAG_FONT = 1 shl 13
        const val FLAG_MEDIA = 1 shl 14
        const val FLAG_PING = 1 shl 15
        const val FLAG_WEBSOCKET = 1 shl 16
        const val FLAG_NOT_STYLESHEET = 1 shl 17
        const val FLAG_NOT_FONT = 1 shl 18
        const val FLAG_NOT_MEDIA = 1 shl 19
        const val FLAG_NOT_PING = 1 shl 20
        const val FLAG_NOT_WEBSOCKET = 1 shl 21

        private const val POSITIVE_TYPE_MASK =
            FLAG_SCRIPT or
                FLAG_IMAGE or
                FLAG_SUBDOCUMENT or
                FLAG_XHR or
                FLAG_STYLESHEET or
                FLAG_FONT or
                FLAG_MEDIA or
                FLAG_PING or
                FLAG_WEBSOCKET
        private const val NEGATED_TYPE_MASK =
            FLAG_NOT_SCRIPT or
                FLAG_NOT_IMAGE or
                FLAG_NOT_SUBDOCUMENT or
                FLAG_NOT_XHR or
                FLAG_NOT_STYLESHEET or
                FLAG_NOT_FONT or
                FLAG_NOT_MEDIA or
                FLAG_NOT_PING or
                FLAG_NOT_WEBSOCKET
        private const val NETWORK_CONSTRAINT_MASK =
            FLAG_THIRD_PARTY or FLAG_FIRST_PARTY or POSITIVE_TYPE_MASK or NEGATED_TYPE_MASK

        val EMPTY = RuleOptions()

        private fun resourceTypeFlag(type: ShieldResourceType): Int = when (type) {
            ShieldResourceType.SCRIPT -> FLAG_SCRIPT
            ShieldResourceType.IMAGE -> FLAG_IMAGE
            ShieldResourceType.SUBDOCUMENT -> FLAG_SUBDOCUMENT
            ShieldResourceType.XMLHTTPREQUEST -> FLAG_XHR
            ShieldResourceType.STYLESHEET -> FLAG_STYLESHEET
            ShieldResourceType.FONT -> FLAG_FONT
            ShieldResourceType.MEDIA -> FLAG_MEDIA
            ShieldResourceType.PING -> FLAG_PING
            ShieldResourceType.WEBSOCKET -> FLAG_WEBSOCKET
            ShieldResourceType.DOCUMENT -> FLAG_DOCUMENT
            ShieldResourceType.OTHER -> 0
        }

        fun parse(rawOptions: String?): RuleOptions? {
            if (rawOptions.isNullOrBlank()) return EMPTY
            var flags = 0
            var includes: MutableSet<String>? = null
            var excludes: MutableSet<String>? = null
            var hasUnsupportedOnly = false

            val tokens = rawOptions.split(',')
            for (rawToken in tokens) {
                val token = rawToken.trim().lowercase(Locale.US)
                if (token.isEmpty()) continue
                when {
                    token == "third-party" || token == "3p" -> flags = flags or FLAG_THIRD_PARTY
                    token == "~third-party" || token == "~3p" || token == "first-party" || token == "1p" ->
                        flags = flags or FLAG_FIRST_PARTY
                    token == "script" -> flags = flags or FLAG_SCRIPT
                    token == "~script" -> flags = flags or FLAG_NOT_SCRIPT
                    token == "image" -> flags = flags or FLAG_IMAGE
                    token == "~image" -> flags = flags or FLAG_NOT_IMAGE
                    token == "subdocument" || token == "frame" -> flags = flags or FLAG_SUBDOCUMENT
                    token == "~subdocument" || token == "~frame" -> flags = flags or FLAG_NOT_SUBDOCUMENT
                    token == "xmlhttprequest" || token == "xhr" -> flags = flags or FLAG_XHR
                    token == "~xmlhttprequest" || token == "~xhr" -> flags = flags or FLAG_NOT_XHR
                    token == "stylesheet" || token == "css" -> flags = flags or FLAG_STYLESHEET
                    token == "~stylesheet" || token == "~css" -> flags = flags or FLAG_NOT_STYLESHEET
                    token == "font" -> flags = flags or FLAG_FONT
                    token == "~font" -> flags = flags or FLAG_NOT_FONT
                    token == "media" -> flags = flags or FLAG_MEDIA
                    token == "~media" -> flags = flags or FLAG_NOT_MEDIA
                    token == "ping" || token == "beacon" -> flags = flags or FLAG_PING
                    token == "~ping" || token == "~beacon" -> flags = flags or FLAG_NOT_PING
                    token == "websocket" -> flags = flags or FLAG_WEBSOCKET
                    token == "~websocket" -> flags = flags or FLAG_NOT_WEBSOCKET
                    token == "popup" || token == "popunder" -> flags = flags or FLAG_POPUP
                    token == "document" || token == "doc" || token == "all" -> flags = flags or FLAG_DOCUMENT
                    token.startsWith("domain=") -> {
                        val domainSpec = token.removePrefix("domain=")
                        domainSpec.split('|').forEach { entry ->
                            val clean = entry.trim().removePrefix("www.")
                            if (clean.startsWith("~")) {
                                val d = clean.removePrefix("~")
                                if (d.contains('.')) {
                                    if (excludes == null) excludes = hashSetOf()
                                    excludes!!.add(d)
                                }
                            } else if (clean.contains('.')) {
                                if (includes == null) includes = hashSetOf()
                                includes!!.add(clean)
                            }
                        }
                    }
                    token.startsWith("redirect=") ||
                        token.startsWith("redirect-rule=") ||
                        token.startsWith("removeparam") ||
                        token.startsWith("csp=") ||
                        token.startsWith("replace=") ||
                        token == "important" ||
                        token == "match-case" ||
                        token == "object" ||
                        token == "other" ||
                        token.startsWith("~") -> {
                        if (token.startsWith("redirect=") ||
                            token.startsWith("redirect-rule=") ||
                            token.startsWith("csp=") ||
                            token.startsWith("replace=")
                        ) {
                            hasUnsupportedOnly = true
                        }
                    }
                }
            }

            if (hasUnsupportedOnly && flags == 0 && includes == null && excludes == null) {
                return null
            }
            return RuleOptions(flags, includes, excludes)
        }
    }
}

internal data class OptionPatternRule(
    val patternLabel: String,
    val regex: Regex,
    val options: RuleOptions
)

/**
 * High-speed immutable rule snapshot combining HashSet lookup, reversed-domain prefix tries,
 * option-aware matchers ($third-party, $script, $image, $subdocument, $xmlhttprequest),
 * cosmetic selectors (## / #@#), and pre-compiled regular expressions for lock-free matching.
 * Supports exception rules (@@) for compatibility with EasyList / AdGuard.
 */
internal class CompiledRuleSet(
    val exactHosts: HashSet<String>,
    private val domainSuffixTrie: DomainSuffixTrie,
    private val domainOptionSuffixTrie: DomainOptionSuffixTrie,
    private val urlPrefixTrie: CharPrefixTrie,
    private val urlRegexes: List<Regex>,
    private val optionPatternRules: List<OptionPatternRule>,
    val redirectDomains: HashSet<String>,
    private val redirectPatterns: List<String>,
    private val redirectRegexes: List<Regex>,
    val globalCosmeticSelectors: List<String> = emptyList(),
    val domainCosmeticSelectors: Map<String, List<String>> = emptyMap(),
    private val cosmeticExceptions: Map<String, Set<String>> = emptyMap(),
    private val exceptions: CompiledRuleSet? = null
) {
    val totalHostRules: Int
        get() = exactHosts.size +
            domainOptionSuffixTrie.ruleCount +
            urlRegexes.size +
            optionPatternRules.size +
            globalCosmeticSelectors.size +
            domainCosmeticSelectors.values.sumOf { it.size } +
            (exceptions?.totalHostRules ?: 0)

    val totalRedirectRules: Int
        get() = redirectDomains.size + redirectPatterns.size + redirectRegexes.size

    /**
     * Checks if the given URL/host should be blocked (backward-compatible 2-arg overload).
     */
    fun matchesAdOrTracker(url: String, host: String?): String? =
        matchesAdOrTracker(
            url = url,
            host = host,
            isThirdParty = false,
            resourceType = ShieldResourceType.OTHER,
            pageHost = null
        )

    /**
     * Checks if the given URL/host should be blocked considering third-party status,
     * resource type ($script, $image, $subdocument, $xmlhttprequest), and page host.
     * @return The pattern that matched, or null if allowed.
     */
    fun matchesAdOrTracker(
        url: String,
        host: String?,
        isThirdParty: Boolean,
        resourceType: ShieldResourceType = ShieldResourceType.OTHER,
        pageHost: String? = null
    ): String? {
        if (exceptions != null &&
            exceptions.matchesAdOrTrackerInternal(url, host, isThirdParty, resourceType, pageHost) != null
        ) {
            return null
        }
        return matchesAdOrTrackerInternal(url, host, isThirdParty, resourceType, pageHost)
    }

    private fun matchesAdOrTrackerInternal(
        url: String,
        host: String?,
        isThirdParty: Boolean,
        resourceType: ShieldResourceType,
        pageHost: String?
    ): String? {
        if (!host.isNullOrEmpty()) {
            val lowerHost = host.lowercase(Locale.US)
            // 1. Check exact host or subdomain match via trie
            domainSuffixTrie.findMatch(lowerHost)?.let { return it }
            // 2. Fallback to exact host set
            if (exactHosts.contains(lowerHost)) return lowerHost
            // 3. Option-bearing domain rules ($third-party, $script, $subdocument, etc.)
            domainOptionSuffixTrie.findMatch(lowerHost, isThirdParty, resourceType, pageHost)?.let {
                return it
            }
        }

        val lowerUrl = url.lowercase(Locale.US)
        // 4. Prefix match (fast)
        urlPrefixTrie.findMatch(lowerUrl)?.let { return it }

        // 5. Option-bearing pattern/regex rules
        for (optRule in optionPatternRules) {
            if (optRule.options.matches(isThirdParty, resourceType, pageHost) &&
                optRule.regex.containsMatchIn(lowerUrl)
            ) {
                return optRule.patternLabel
            }
        }

        // 6. Generic regex match
        for (regex in urlRegexes) {
            if (regex.containsMatchIn(lowerUrl)) {
                return regex.pattern
            }
        }
        return null
    }

    fun matchesRedirectBlacklist(targetUrl: String, targetHost: String?): Boolean {
        if (exceptions != null && exceptions.matchesRedirectBlacklistInternal(targetUrl, targetHost)) {
            return false
        }
        return matchesRedirectBlacklistInternal(targetUrl, targetHost)
    }

    private fun matchesRedirectBlacklistInternal(targetUrl: String, targetHost: String?): Boolean {
        if (!targetHost.isNullOrEmpty()) {
            val lowerHost = targetHost.lowercase(Locale.US)
            if (redirectDomains.contains(lowerHost)) return true

            var candidate = lowerHost
            while (true) {
                if (redirectDomains.contains(candidate)) return true
                val dotIndex = candidate.indexOf('.')
                if (dotIndex < 0 || dotIndex + 1 >= candidate.length) break
                candidate = candidate.substring(dotIndex + 1)
            }
        }
        val lowerTarget = targetUrl.lowercase(Locale.US)
        if (redirectPatterns.any { lowerTarget.contains(it) }) return true
        return redirectRegexes.any { it.containsMatchIn(lowerTarget) }
    }

    fun cosmeticSelectorsForSite(pageHost: String?, maxSelectors: Int = 400): List<String> {
        val cleanHost = pageHost?.trim()?.lowercase(Locale.US)?.removePrefix("www.")
        val excluded = buildSet {
            cosmeticExceptions["*"]?.let { addAll(it) }
            if (!cleanHost.isNullOrBlank()) {
                var candidate: String = cleanHost
                while (true) {
                    cosmeticExceptions[candidate]?.let { addAll(it) }
                    val dotIndex = candidate.indexOf('.')
                    if (dotIndex < 0 || dotIndex + 1 >= candidate.length) break
                    candidate = candidate.substring(dotIndex + 1)
                }
            }
        }
        val result = LinkedHashSet<String>()
        if (!cleanHost.isNullOrBlank() && domainCosmeticSelectors.isNotEmpty()) {
            var candidate: String = cleanHost
            while (true) {
                domainCosmeticSelectors[candidate]?.forEach { sel ->
                    if (sel !in excluded && result.size < maxSelectors) {
                        result.add(sel)
                    }
                }
                val dotIndex = candidate.indexOf('.')
                if (dotIndex < 0 || dotIndex + 1 >= candidate.length) break
                candidate = candidate.substring(dotIndex + 1)
            }
        }
        for (sel in globalCosmeticSelectors) {
            if (result.size >= maxSelectors) break
            if (sel !in excluded) {
                result.add(sel)
            }
        }
        return result.toList()
    }

    fun withExceptions(exceptions: CompiledRuleSet): CompiledRuleSet {
        return CompiledRuleSet(
            exactHosts = exactHosts,
            domainSuffixTrie = domainSuffixTrie,
            domainOptionSuffixTrie = domainOptionSuffixTrie,
            urlPrefixTrie = urlPrefixTrie,
            urlRegexes = urlRegexes,
            optionPatternRules = optionPatternRules,
            redirectDomains = redirectDomains,
            redirectPatterns = redirectPatterns,
            redirectRegexes = redirectRegexes,
            globalCosmeticSelectors = globalCosmeticSelectors,
            domainCosmeticSelectors = domainCosmeticSelectors,
            cosmeticExceptions = cosmeticExceptions,
            exceptions = exceptions
        )
    }

    companion object {
        val EMPTY = CompiledRuleSet(
            exactHosts = hashSetOf(),
            domainSuffixTrie = DomainSuffixTrie(),
            domainOptionSuffixTrie = DomainOptionSuffixTrie(),
            urlPrefixTrie = CharPrefixTrie(),
            urlRegexes = emptyList(),
            optionPatternRules = emptyList(),
            redirectDomains = hashSetOf(),
            redirectPatterns = emptyList(),
            redirectRegexes = emptyList(),
            globalCosmeticSelectors = emptyList(),
            domainCosmeticSelectors = emptyMap(),
            cosmeticExceptions = emptyMap()
        )
    }
}

/**
 * Reversed-label trie for O(labels) domain suffix matching.
 */
internal class DomainSuffixTrie {
    private class Node {
        val children = HashMap<String, Node>(4)
        var terminalRule: String? = null
    }

    private val root = Node()

    fun insert(domain: String) {
        val labels = domain.lowercase(Locale.US).trim('.').split('.')
        if (labels.isEmpty()) return
        var current = root
        for (i in labels.indices.reversed()) {
            val label = labels[i]
            if (label.isEmpty()) continue
            current = current.children.getOrPut(label) { Node() }
        }
        current.terminalRule = domain
    }

    fun findMatch(host: String): String? {
        val labels = host.lowercase(Locale.US).trim('.').split('.')
        var current = root
        for (i in labels.indices.reversed()) {
            val next = current.children[labels[i]] ?: return null
            next.terminalRule?.let { return it }
            current = next
        }
        return null
    }
}

/**
 * Reversed-label trie for O(labels) domain rules carrying AdBlock options ($third-party, $script, etc.).
 */
internal class DomainOptionSuffixTrie {
    private class Node {
        val children = HashMap<String, Node>(4)
        var rules: MutableList<Pair<String, RuleOptions>>? = null
    }

    private val root = Node()
    var ruleCount: Int = 0
        private set

    fun insert(domain: String, options: RuleOptions) {
        val labels = domain.lowercase(Locale.US).trim('.').split('.')
        if (labels.isEmpty()) return
        var current = root
        for (i in labels.indices.reversed()) {
            val label = labels[i]
            if (label.isEmpty()) continue
            current = current.children.getOrPut(label) { Node() }
        }
        val list = current.rules ?: ArrayList<Pair<String, RuleOptions>>(2).also { current.rules = it }
        list.add(domain to options)
        ruleCount += 1
    }

    fun findMatch(
        host: String,
        isThirdParty: Boolean,
        resourceType: ShieldResourceType,
        pageHost: String?
    ): String? {
        val labels = host.lowercase(Locale.US).trim('.').split('.')
        var current = root
        for (i in labels.indices.reversed()) {
            val next = current.children[labels[i]] ?: return null
            next.rules?.forEach { (domain, options) ->
                if (options.matches(isThirdParty, resourceType, pageHost)) {
                    return domain
                }
            }
            current = next
        }
        return null
    }
}

/**
 * Character-based prefix trie for URL prefix rules.
 */
internal class CharPrefixTrie {
    private class Node {
        val children = HashMap<Char, Node>(4)
        var terminalPrefix: String? = null
    }

    private val root = Node()

    fun insert(prefix: String) {
        if (prefix.isBlank()) return
        var current = root
        for (ch in prefix.lowercase(Locale.US)) {
            current = current.children.getOrPut(ch) { Node() }
        }
        current.terminalPrefix = prefix
    }

    fun findMatch(text: String): String? {
        var current = root
        for (ch in text) {
            val next = current.children[ch] ?: return null
            next.terminalPrefix?.let { return it }
            current = next
        }
        return null
    }
}

internal object RuleListParser {

    private val HOSTS_LINE_WHITESPACE_REGEX = Regex("""\s+""")
    private const val MAX_GLOBAL_COSMETIC_SELECTORS = 600
    private const val MAX_REGEX_RULES = 2_500
    private const val MAX_OPTION_PATTERN_RULES = 2_500

    fun parse(rawContent: String): CompiledRuleSet {
        val trimmed = rawContent.trim()
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            return parseJson(trimmed)
        }

        val blockLines = mutableListOf<String>()
        val exceptionLines = mutableListOf<String>()
        val globalCosmetic = LinkedHashSet<String>()
        val domainCosmetic = linkedMapOf<String, LinkedHashSet<String>>()
        val cosmeticExceptions = linkedMapOf<String, LinkedHashSet<String>>()

        trimmed.lineSequence().forEach { line ->
            val l = line.trim()
            if (l.isEmpty() || l.startsWith("!") || l.startsWith("[")) return@forEach

            // Extended AdBlock/uBlock scriptlet or procedural syntax: skip safely
            if (l.contains("#$#") || l.contains("#?#") || l.contains("#@$#") || l.contains("#@?#")) {
                return@forEach
            }

            // Cosmetic exception rule: domain#@#selector or #@#selector
            val cosmeticExceptionIdx = l.indexOf("#@#")
            if (cosmeticExceptionIdx >= 0) {
                val domainsPart = l.substring(0, cosmeticExceptionIdx).trim()
                val selector = l.substring(cosmeticExceptionIdx + 3).trim()
                if (isSafeCssSelector(selector)) {
                    if (domainsPart.isEmpty()) {
                        cosmeticExceptions.getOrPut("*") { linkedSetOf() }.add(selector)
                    } else {
                        domainsPart.split(',').forEach { rawDomain ->
                            val cleanDomain = rawDomain.trim().lowercase(Locale.US).removePrefix("www.")
                            if (cleanDomain.contains('.') && !cleanDomain.startsWith("~")) {
                                cosmeticExceptions.getOrPut(cleanDomain) { linkedSetOf() }.add(selector)
                            }
                        }
                    }
                }
                return@forEach
            }

            // Cosmetic hiding rule: ##selector or domain1,domain2##selector
            val cosmeticIdx = l.indexOf("##")
            if (cosmeticIdx >= 0) {
                val domainsPart = l.substring(0, cosmeticIdx).trim()
                val selector = l.substring(cosmeticIdx + 2).trim()
                if (isSafeCssSelector(selector)) {
                    if (domainsPart.isEmpty()) {
                        if (isSafeGlobalCosmeticSelector(selector) && globalCosmetic.size < MAX_GLOBAL_COSMETIC_SELECTORS) {
                            globalCosmetic.add(selector)
                        }
                    } else {
                        val rawDomains = domainsPart.split(',').map { it.trim().lowercase(Locale.US).removePrefix("www.") }
                        val hasPositiveDomain = rawDomains.any { it.contains('.') && !it.startsWith("~") }
                        rawDomains.forEach { cleanDomain ->
                            if (cleanDomain.startsWith("~")) {
                                val negated = cleanDomain.removePrefix("~")
                                if (negated.contains('.')) {
                                    cosmeticExceptions.getOrPut(negated) { linkedSetOf() }.add(selector)
                                }
                            } else if (cleanDomain.contains('.')) {
                                domainCosmetic.getOrPut(cleanDomain) { linkedSetOf() }.add(selector)
                            }
                        }
                        if (!hasPositiveDomain && isSafeGlobalCosmeticSelector(selector) && globalCosmetic.size < MAX_GLOBAL_COSMETIC_SELECTORS) {
                            globalCosmetic.add(selector)
                        }
                    }
                }
                return@forEach
            }

            // Plain '#' comment (when not ## or #@#, already handled above)
            if (l.startsWith("#")) return@forEach

            if (l.startsWith("@@")) {
                exceptionLines.add(l.substring(2))
            } else {
                blockLines.add(l)
            }
        }

        val blockSet = parseTextLines(
            lines = blockLines.asSequence(),
            globalCosmeticSelectors = globalCosmetic.toList(),
            domainCosmeticSelectors = domainCosmetic.mapValues { (_, v) -> v.toList() },
            cosmeticExceptions = cosmeticExceptions.mapValues { (_, v) -> v.toSet() }
        )
        val exceptionSet = parseTextLines(exceptionLines.asSequence())

        return blockSet.withExceptions(exceptionSet)
    }

    private fun parseTextLines(
        lines: Sequence<String>,
        globalCosmeticSelectors: List<String> = emptyList(),
        domainCosmeticSelectors: Map<String, List<String>> = emptyMap(),
        cosmeticExceptions: Map<String, Set<String>> = emptyMap()
    ): CompiledRuleSet {
        val exactHosts = HashSet<String>(1024)
        val domainTrie = DomainSuffixTrie()
        val domainOptionTrie = DomainOptionSuffixTrie()
        val prefixTrie = CharPrefixTrie()
        val urlRegexes = ArrayList<Regex>(128)
        val optionPatternRules = ArrayList<OptionPatternRule>(128)
        val redirectDomains = HashSet<String>(128)
        val redirectPatterns = ArrayList<String>(64)
        val redirectRegexes = ArrayList<Regex>(32)

        lines.forEach { rawLine ->
            var line = rawLine.trim()
            if (line.isEmpty()) return@forEach

            // 1. Hosts Format (supports spaces AND tabs, plus multiple hosts per line)
            if (isHostsEntryPrefix(line)) {
                val withoutComment = line.substringBefore('#').trim()
                val tokens = withoutComment.split(HOSTS_LINE_WHITESPACE_REGEX)
                for (i in 1 until tokens.size) {
                    val host = tokens[i].trim().lowercase(Locale.US).removePrefix("www.")
                    if (isPlainHost(host) && !isLocalHostsAlias(host)) {
                        exactHosts.add(host)
                        domainTrie.insert(host)
                    }
                }
                return@forEach
            }

            // 2. Separate options ($third-party, $script, $image, $subdocument, $xmlhttprequest, $popup, etc.)
            val dollarIdx = findOptionsSeparatorIndex(line)
            val rawOptions = if (dollarIdx >= 0) line.substring(dollarIdx + 1) else null
            if (dollarIdx >= 0) {
                line = line.substring(0, dollarIdx).trim()
            }
            if (line.isEmpty()) return@forEach

            val parsedOptions = RuleOptions.parse(rawOptions) ?: return@forEach
            val isExplicitRedirect = line.startsWith("redirect:", ignoreCase = true)
            if (isExplicitRedirect) {
                line = line.substringAfter(':').trim()
            }
            val isRedirect = isExplicitRedirect || parsedOptions.isPopup
            val skipNetworkList = isExplicitRedirect || parsedOptions.isPopupOnly

            // 3. Handle AdBlock Anchoring
            var startsWithAnchor = false
            if (line.startsWith("||")) {
                startsWithAnchor = true
                line = line.removePrefix("||")
            }

            // 4. Regex Rule?
            if (line.startsWith("/") && line.endsWith("/") && line.length > 2) {
                val pattern = line.substring(1, line.length - 1)
                runCatching { Regex(pattern, RegexOption.IGNORE_CASE) }
                    .getOrNull()?.let { regex ->
                        if (isRedirect) redirectRegexes.add(regex)
                        if (!skipNetworkList) {
                            if (parsedOptions.hasNetworkConstraints) {
                                if (optionPatternRules.size < MAX_OPTION_PATTERN_RULES) {
                                    optionPatternRules.add(OptionPatternRule(pattern, regex, parsedOptions))
                                }
                            } else if (urlRegexes.size < MAX_REGEX_RULES) {
                                urlRegexes.add(regex)
                            }
                        }
                    }
                return@forEach
            }

            // 5. Categorize and convert to efficient matchers
            val anchoredHostCandidate = line.substringBefore('^').substringBefore('/')
            val hasPathBeyondHost = startsWithAnchor &&
                line.length > anchoredHostCandidate.length + 1 &&
                line.substring(anchoredHostCandidate.length).any { it != '^' }

            if (startsWithAnchor && !hasPathBeyondHost && isPlainHost(anchoredHostCandidate)) {
                val host = anchoredHostCandidate.lowercase(Locale.US).removePrefix("www.")
                if (isRedirect) {
                    redirectDomains.add(host)
                }
                if (!skipNetworkList) {
                    if (parsedOptions.hasNetworkConstraints) {
                        domainOptionTrie.insert(host, parsedOptions)
                    } else {
                        exactHosts.add(host)
                        domainTrie.insert(host)
                    }
                }
            } else if (line.contains('*') || line.contains('^') || line.startsWith('|') || line.endsWith('|')) {
                val regex = adblockToRegex(line, startsWithAnchor)
                if (isRedirect) redirectRegexes.add(regex)
                if (!skipNetworkList) {
                    if (parsedOptions.hasNetworkConstraints) {
                        if (optionPatternRules.size < MAX_OPTION_PATTERN_RULES) {
                            optionPatternRules.add(OptionPatternRule(line, regex, parsedOptions))
                        }
                    } else if (urlRegexes.size < MAX_REGEX_RULES) {
                        urlRegexes.add(regex)
                    }
                }
            } else if (isPlainHost(line)) {
                val host = line.lowercase(Locale.US).removePrefix("www.")
                if (isRedirect) {
                    redirectDomains.add(host)
                }
                if (!skipNetworkList) {
                    if (parsedOptions.hasNetworkConstraints) {
                        domainOptionTrie.insert(host, parsedOptions)
                    } else {
                        exactHosts.add(host)
                        domainTrie.insert(host)
                    }
                }
            } else if (line.length >= 4) {
                if (isExplicitRedirect) {
                    redirectPatterns.add(line.lowercase(Locale.US))
                } else if (parsedOptions.hasNetworkConstraints) {
                    if (optionPatternRules.size < MAX_OPTION_PATTERN_RULES) {
                        val regex = Regex(Regex.escape(line), RegexOption.IGNORE_CASE)
                        optionPatternRules.add(OptionPatternRule(line, regex, parsedOptions))
                    }
                } else if (line.startsWith("http")) {
                    prefixTrie.insert(line)
                } else if (urlRegexes.size < MAX_REGEX_RULES) {
                    urlRegexes.add(Regex(Regex.escape(line), RegexOption.IGNORE_CASE))
                }
            }
        }

        return CompiledRuleSet(
            exactHosts = exactHosts,
            domainSuffixTrie = domainTrie,
            domainOptionSuffixTrie = domainOptionTrie,
            urlPrefixTrie = prefixTrie,
            urlRegexes = urlRegexes,
            optionPatternRules = optionPatternRules,
            redirectDomains = redirectDomains,
            redirectPatterns = redirectPatterns,
            redirectRegexes = redirectRegexes,
            globalCosmeticSelectors = globalCosmeticSelectors,
            domainCosmeticSelectors = domainCosmeticSelectors,
            cosmeticExceptions = cosmeticExceptions
        )
    }

    private fun isHostsEntryPrefix(line: String): Boolean {
        if (line.length < 3) return false
        val firstWs = line.indexOfFirst { it == ' ' || it == '\t' }
        if (firstWs <= 0) return false
        val ip = line.substring(0, firstWs)
        return ip == "0.0.0.0" || ip == "127.0.0.1" || ip == "::" || ip == "::1" || ip == "0"
    }

    private fun isLocalHostsAlias(host: String): Boolean =
        host == "localhost" ||
            host == "localhost.localdomain" ||
            host == "local" ||
            host == "broadcasthost" ||
            host == "0.0.0.0" ||
            host == "ip6-localhost" ||
            host == "ip6-loopback"

    private fun findOptionsSeparatorIndex(line: String): Int {
        // Regex rules (/.../) can contain '$' inside regex body; options follow the closing '/'
        if (line.startsWith("/")) {
            val lastSlash = line.lastIndexOf('/')
            if (lastSlash > 0) {
                val afterSlash = line.indexOf('$', startIndex = lastSlash + 1)
                return afterSlash
            }
            return -1
        }
        return line.lastIndexOf('$')
    }

    private fun isSafeCssSelector(selector: String): Boolean {
        if (selector.isBlank() || selector.length > 260) return false
        val lower = selector.lowercase(Locale.US)
        if (lower.contains("{") ||
            lower.contains("}") ||
            lower.contains("</") ||
            lower.contains("<script") ||
            lower.contains("\n") ||
            lower.contains("\r") ||
            lower.contains("+js(") ||
            lower.contains(":has(") ||
            lower.contains(":has-text(") ||
            lower.contains(":-abp-") ||
            lower.contains(":xpath(") ||
            lower.contains(":matches-css(") ||
            lower.contains(":upward(") ||
            lower.contains(":remove(")
        ) {
            return false
        }
        return true
    }

    private fun isSafeGlobalCosmeticSelector(selector: String): Boolean {
        val lower = selector.trim().lowercase(Locale.US)
        if (lower in setOf("video", "audio", "iframe", "img", "button", "a", "div", "span")) {
            return false
        }
        if (lower.contains("div[id*=\"ad-\"]") ||
            lower.contains("div[class*=\"banner\"]") ||
            lower.contains("[class*=\"player\"") ||
            lower.contains("[id*=\"player\"") ||
            lower.contains("video") ||
            lower.contains("poster") ||
            lower.contains("thumb")
        ) {
            return false
        }
        return true
    }

    private fun isPlainHost(candidate: String): Boolean {
        if (candidate.isEmpty() ||
            candidate.contains(' ') ||
            candidate.contains('\t') ||
            candidate.contains('/') ||
            candidate.contains('*') ||
            candidate.contains('^') ||
            candidate.contains(':')
        ) {
            return false
        }
        return candidate.contains('.') && !candidate.startsWith('.') && !candidate.endsWith('.')
    }

    private fun adblockToRegex(pattern: String, domainAnchored: Boolean): Regex {
        var p = pattern
        val startAnchor = p.startsWith("|")
        if (startAnchor) p = p.removePrefix("|")
        val endAnchor = p.endsWith("|")
        if (endAnchor) p = p.removeSuffix("|")

        val sb = StringBuilder()
        if (domainAnchored) {
            sb.append("^https?://([a-z0-9-]+\\.)*")
        } else if (startAnchor) {
            sb.append("^")
        }

        val parts = p.split('*')
        for (i in parts.indices) {
            val part = parts[i]
            val subParts = part.split('^')
            for (j in subParts.indices) {
                sb.append(Regex.escape(subParts[j]))
                if (j < subParts.size - 1) {
                    sb.append("([^a-zA-Z0-9_\\-\\.\\%]|$)")
                }
            }
            if (i < parts.size - 1) {
                sb.append(".*")
            }
        }

        if (endAnchor) {
            sb.append("$")
        }

        return Regex(sb.toString(), RegexOption.IGNORE_CASE)
    }

    private fun parseJson(jsonText: String): CompiledRuleSet {
        val lines = mutableListOf<String>()
        runCatching {
            if (jsonText.startsWith("[")) {
                extractJsonStringArray(jsonText, 0).first.forEach { item ->
                    if (item.isNotBlank()) lines.add(item)
                }
            } else {
                listOf("hosts", "rules", "patterns", "redirects").forEach { key ->
                    findJsonArrayForKey(jsonText, key).forEach { item ->
                        val prefix = if (key == "redirects") "redirect:" else ""
                        if (item.isNotBlank()) lines.add("$prefix$item")
                    }
                }
            }
        }
        return parseTextLines(lines.asSequence())
    }

    private fun findJsonArrayForKey(json: String, key: String): List<String> {
        val pattern = Regex("\"${Regex.escape(key)}\"\\s*:\\s*\\[")
        val match = pattern.find(json) ?: return emptyList()
        return extractJsonStringArray(json, match.range.last).first
    }

    private fun extractJsonStringArray(json: String, startIndex: Int): Pair<List<String>, Int> {
        val result = mutableListOf<String>()
        var i = startIndex
        if (i >= json.length || json[i] != '[') return result to i
        i++
        while (i < json.length) {
            when (json[i]) {
                ']' -> return result to (i + 1)
                '"' -> {
                    val sb = StringBuilder()
                    i++
                    while (i < json.length) {
                        val c = json[i]
                        if (c == '\\' && i + 1 < json.length) {
                            val next = json[i + 1]
                            sb.append(when (next) {
                                'n' -> '\n'; 'r' -> '\r'; 't' -> '\t'; else -> next
                            })
                            i += 2
                        } else if (c == '"') {
                            i++
                            break
                        } else {
                            sb.append(c); i++
                        }
                    }
                    result.add(sb.toString())
                }
                else -> i++
            }
        }
        return result to i
    }
}

internal object DomainUtils {
    private val multiPartTlds = setOf(
        "co.uk", "org.uk", "com.au", "com.br", "com.ar", "com.mx", "com.es", "co.jp"
    )

    fun extractHost(url: String?): String? {
        if (url.isNullOrBlank()) return null
        return runCatching {
            val uri = URI(url)
            val host = uri.host?.lowercase(Locale.US)
            host?.removePrefix("www.")
        }.getOrNull()
    }

    fun registrableDomain(host: String?): String? {
        if (host.isNullOrBlank()) return null
        val clean = host.lowercase(Locale.US).removePrefix("www.")
        val parts = clean.split('.')
        if (parts.size <= 2) return clean

        val lastTwo = "${parts[parts.size - 2]}.${parts[parts.size - 1]}"
        return if (lastTwo in multiPartTlds && parts.size >= 3) {
            "${parts[parts.size - 3]}.$lastTwo"
        } else {
            lastTwo
        }
    }
}
