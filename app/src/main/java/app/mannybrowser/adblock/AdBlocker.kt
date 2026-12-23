package app.mannybrowser.adblock

/**
 * ABP/uBlock-style filter engine for the lists Manny downloads (EasyList,
 * EasyPrivacy, uBlock filters, Peter Lowe's list ...).
 *
 * Network rules supported:
 *  - ||host^, ||host/path*, |http://..., plain substrings, * wildcards, ^ separators
 *  - $third-party / ~third-party, $domain=a.com|~b.com
 *  - resource types: script, image, stylesheet, font, media, xmlhttprequest,
 *    subdocument, object, ping, websocket, other (and ~negations)
 *  - @@ exceptions, including @@||site^$document (site fully allowed)
 *
 * Cosmetic rules supported: ##selector (generic), domain##selector (per site),
 * ~domain exclusions and #@# exceptions. Procedural/scriptlet forms (:has-text,
 * :xpath, +js(...), ...) are skipped on purpose.
 *
 * Rules with options this engine cannot honour ($redirect, $removeparam, $csp,
 * $badfilter, $important ...) are skipped: better to under-block than to break
 * pages with a half-correct rule.
 *
 * Lookup is token-indexed (like ABP): a request only tests the few rules that
 * share an alphanumeric token with its URL, so ~100k rules stay fast.
 *
 * Pure Kotlin, no Android imports, so the JVM unit tests cover it.
 */
class AdBlocker {

    class NetRule(
        val segments: Array<String>,
        val anchorHost: Boolean,
        val anchorStart: Boolean,
        val anchorEnd: Boolean,
        /** 0 = any, 1 = third-party only, 2 = first-party only. */
        val thirdParty: Int,
        /** 0 = any type, otherwise bit mask of TYPE_* the rule is limited to. */
        val types: Int,
        val includeDomains: Array<String>?,
        val excludeDomains: Array<String>?,
    )

    class GenericSelector(val selector: String, val excludeDomains: Array<String>?)

    class Compiled(
        val blockedHosts: Set<String>,
        val blockedThirdPartyHosts: Set<String>,
        val exceptionHosts: Set<String>,
        val documentExceptionHosts: Set<String>,
        val blockIndex: Map<String, List<NetRule>>,
        val blockLoose: List<NetRule>,
        val exceptionIndex: Map<String, List<NetRule>>,
        val exceptionLoose: List<NetRule>,
        val genericSelectors: List<GenericSelector>,
        val siteSelectors: Map<String, List<String>>,
        val selectorExceptions: Map<String, Set<String>>,
        val ruleCount: Int,
        val importantIndex: Map<String, List<NetRule>> = emptyMap(),
        val importantLoose: List<NetRule> = emptyList(),
        /** Extended cosmetic rules (:has-text / :upward) run by the in-page JS runner. */
        val extSite: Map<String, List<String>> = emptyMap(),
        val extGeneric: List<String> = emptyList(),
    )

    @Volatile
    var compiled: Compiled? = null
        private set

    @Volatile
    var blockedCount: Int = 0
        private set

    fun load(listTexts: Iterable<String>) {
        compiled = parse(listTexts)
    }

    fun resetCount() {
        blockedCount = 0
    }

    fun isReady(): Boolean = compiled != null

    /**
     * @param possibleTypes TYPE_* bits the request could be (see [guessTypes]); the
     * default accepts every rule that is not limited to a type the request cannot be.
     */
    fun shouldBlock(pageUrl: String?, requestUrl: String, possibleTypes: Int = WEB_RESOURCE_TYPES): Boolean {
        val c = compiled ?: return false
        val url = requestUrl.lowercase()
        val reqHost = hostOf(url) ?: return false
        val pageHost = pageUrl?.let { hostOf(it) }
        if (pageHost != null && matches(c.documentExceptionHosts, pageHost)) return false

        val hs0 = url.indexOf("://") + 3
        val he0 = hostEndOf(url, hs0)
        if (c.importantIndex.isNotEmpty() || c.importantLoose.isNotEmpty()) {
            if (anyRuleMatches(c.importantIndex, c.importantLoose, url, hs0, he0, pageHost, reqHost, possibleTypes)) {
                blockedCount++
                return true
            }
        }
        if (matches(c.exceptionHosts, reqHost)) return false
        var blocked = false
        if (matches(c.blockedHosts, reqHost)) {
            blocked = true
        } else if (matches(c.blockedThirdPartyHosts, reqHost) && isThirdParty(pageHost, reqHost)) {
            blocked = true
        }
        val hostStart = url.indexOf("://") + 3
        val hostEnd = hostEndOf(url, hostStart)
        if (!blocked) {
            blocked = anyRuleMatches(c.blockIndex, c.blockLoose, url, hostStart, hostEnd, pageHost, reqHost, possibleTypes)
        }
        if (!blocked) return false
        if (anyRuleMatches(c.exceptionIndex, c.exceptionLoose, url, hostStart, hostEnd, pageHost, reqHost, possibleTypes)) {
            return false
        }
        blockedCount++
        return true
    }

    /** True when [requestUrl] would be blocked as a main-frame/popup target regardless of the page. */
    fun shouldBlockNavigation(requestUrl: String): Boolean = shouldBlock(null, requestUrl, TYPE_DOCUMENT)

    /** CSS selectors that apply to [pageUrl]: generic plus site-specific, minus exceptions. */
    fun selectorsFor(pageUrl: String?): List<String> {
        val c = compiled ?: return emptyList()
        val host = pageUrl?.let { hostOf(it) }
        if (host != null && matches(c.documentExceptionHosts, host)) return emptyList()
        val out = LinkedHashSet<String>()
        for (g in c.genericSelectors) {
            if (host != null && g.excludeDomains != null && g.excludeDomains.any { hostMatches(host, it) }) continue
            out.add(g.selector)
        }
        if (host != null) {
            var h: String? = host
            while (h != null) {
                c.siteSelectors[h]?.let { out.addAll(it) }
                val dot = h.indexOf('.')
                h = if (dot >= 0) h.substring(dot + 1) else null
            }
            out.removeAll { sel ->
                val ex = c.selectorExceptions[sel]
                ex != null && (ex.contains("*") || ex.any { hostMatches(host, it) })
            }
        } else {
            out.removeAll { sel -> c.selectorExceptions[sel]?.contains("*") == true }
        }
        return out.toList()
    }

    /** JS that injects the cosmetic CSS for [pageUrl] into the current document, or null when none apply. */
    fun cosmeticJs(pageUrl: String?): String? {
        val selectors = selectorsFor(pageUrl)
        val ext = extendedFor(pageUrl)
        val runner = RUNNER_JS.replace("__EXT__", jsQuote(ext.joinToString("\n")))
        if (selectors.isEmpty()) return runner
        // Selectors travel as one newline-joined string and are validated in the page
        // (CSS.supports), so one unsupported selector cannot kill a whole rule.
        return "(function(){if(document.getElementById('manny-adblock'))return;" +
            "var L=" + jsQuote(selectors.joinToString("\n")) + ".split('\\n');var ok=[];" +
            "for(var i=0;i<L.length;i++){try{if(CSS.supports('selector('+L[i]+')'))ok.push(L[i]);}catch(e){}}" +
            "var css='';for(var j=0;j<ok.length;j+=100){css+=ok.slice(j,j+100).join(',')+'{display:none !important;}\\n';}" +
            "if(!css)return;var s=document.createElement('style');s.id='manny-adblock';s.textContent=css;" +
            "(document.head||document.documentElement).appendChild(s);})();" + runner
    }

    fun extendedFor(pageUrl: String?): List<String> {
        val c = compiled ?: return emptyList()
        val host = pageUrl?.let { hostOf(it) } ?: return emptyList()
        if (matches(c.documentExceptionHosts, host)) return emptyList()
        val out = LinkedHashSet<String>()
        var h: String? = host
        while (h != null) {
            c.extSite[h]?.let { out.addAll(it) }
            val dot = h.indexOf('.')
            h = if (dot >= 0) h.substring(dot + 1) else null
        }
        out.addAll(c.extGeneric)
        return out.take(300).toList()
    }

    companion object {
        /** In-page runner: extended selectors, window.open gate, third-party fixed overlay remover. */
        private val RUNNER_JS = (
            "(function(){if(window.__mannyRun)return;window.__mannyRun=1;" +
            "try{var wo=window.open;window.open=function(){var ua=navigator.userActivation;if(ua&&!ua.isActive)return null;return wo.apply(window,arguments);};}catch(e){}" +
            "var X=__EXT__.split('\\n').filter(Boolean);" +
            "function hide(e){if(e&&e.style)e.style.setProperty('display','none','important');}" +
            "function runExt(){for(var i=0;i<X.length;i++){try{var s=X[i];var m=s.match(/^(.*?):has-text\\((.*?)\\)(?::upward\\((.*?)\\))?\\s*$/);var base,txt,up;" +
            "if(m){base=m[1]||'*';txt=m[2];up=m[3];}else{var u=s.match(/^(.*?):upward\\((.*?)\\)\\s*$/);if(!u)continue;base=u[1];up=u[2];txt=null;}" +
            "var re=null;if(txt!==null){var r=txt.match(/^\\/(.*)\\/([gimsu]*)$/);re=r?new RegExp(r[1],r[2]):null;}" +
            "var els=document.querySelectorAll(base);for(var k=0;k<els.length&&k<400;k++){var e=els[k];" +
            "if(txt!==null){var t=e.textContent||'';if(re?!re.test(t):t.indexOf(txt.replace(/^['\"]|['\"]$/g,''))<0)continue;}" +
            "var t2=e;if(up){if(/^\\d+$/.test(up)){for(var n=0;n<+up&&t2;n++)t2=t2.parentElement;}else{t2=e.parentElement?e.parentElement.closest(up):null;}}" +
            "hide(t2);}}catch(er){}}}" +
            "function overlays(){try{var vw=innerWidth,vh=innerHeight;var fr=document.querySelectorAll('iframe');for(var i=0;i<fr.length;i++){var f=fr[i];var h='';try{h=new URL(f.src,location.href).hostname;}catch(e){}" +
            "if(!h||h===location.hostname)continue;var n=f;while(n&&n!==document.body){var cs=getComputedStyle(n);if(cs.position==='fixed'){var r=n.getBoundingClientRect();if(r.width*r.height>0.2*vw*vh&&(+cs.zIndex>=100||cs.zIndex==='auto')){hide(n);}break;}n=n.parentElement;}}}catch(e){}}" +
            "var pending=0;function go(){if(pending)return;pending=1;setTimeout(function(){pending=0;runExt();overlays();},400);}" +
            "go();try{new MutationObserver(go).observe(document.documentElement,{childList:true,subtree:true});}catch(e){}" +
            "setTimeout(function(){},0);})();"
        )

        const val TYPE_SCRIPT = 1
        const val TYPE_IMAGE = 2
        const val TYPE_STYLESHEET = 4
        const val TYPE_FONT = 8
        const val TYPE_MEDIA = 16
        const val TYPE_XHR = 32
        const val TYPE_SUBDOCUMENT = 64
        const val TYPE_OBJECT = 128
        const val TYPE_PING = 256
        const val TYPE_WEBSOCKET = 512
        const val TYPE_OTHER = 1024
        const val TYPE_DOCUMENT = 2048
        const val TYPE_POPUP = 4096
        const val TYPE_ANY = 0x7FFFFFFF
        private const val WEB_RESOURCE_TYPES = 0x7FFFEFFF

        private const val SCRIPTISH = TYPE_SCRIPT or TYPE_XHR or TYPE_OTHER or TYPE_PING

        private val TYPE_NAMES = mapOf(
            "script" to TYPE_SCRIPT,
            "image" to TYPE_IMAGE,
            "stylesheet" to TYPE_STYLESHEET,
            "css" to TYPE_STYLESHEET,
            "font" to TYPE_FONT,
            "media" to TYPE_MEDIA,
            "xmlhttprequest" to TYPE_XHR,
            "xhr" to TYPE_XHR,
            "subdocument" to TYPE_SUBDOCUMENT,
            "frame" to TYPE_SUBDOCUMENT,
            "object" to TYPE_OBJECT,
            "ping" to TYPE_PING,
            "websocket" to TYPE_WEBSOCKET,
            "other" to TYPE_OTHER,
            "document" to TYPE_DOCUMENT,
            "doc" to TYPE_DOCUMENT,
            "popup" to TYPE_POPUP,
        )

        // Options that change what a rule does beyond block/allow: skip those rules.
        private val UNSUPPORTED_OPTIONS = setOf(
            "csp", "redirect", "redirect-rule", "removeparam", "queryprune",
            "replace", "header", "denyallow", "inline-script", "inline-font", "cname", "all",
            "elemhide", "ehide", "generichide", "ghide", "specifichide", "shide", "genericblock",
            "empty", "mp4", "rewrite", "permissions", "urltransform", "xhr-method",
        )

        private val UNSUPPORTED_COSMETIC = listOf(
            ":-abp-", ":has-text", ":xpath", ":matches-css", ":matches-attr", ":matches-media",
            ":matches-path", ":upward", ":remove(", ":style(", "+js(", ":min-text", ":watch-attr",
            ":others", ":nth-ancestor", ":contains(", ":-ms-", ":-moz-", ":if(", ":if-not(", ":not(:has-text",
            "{", "}", "<", "\\0",
        )

        /** Guess which resource types a sub-resource request can be (the WebView does not tell us). */
        fun guessTypes(url: String, accept: String?, isMainFrame: Boolean, fetchDestination: String? = null): Int {
            if (isMainFrame) return TYPE_DOCUMENT
            // Use Chromium's declared destination before falling back to file suffix / Accept.
            // In particular, ad iframes commonly load extensionless URLs with generic Accept.
            when (fetchDestination?.lowercase()) {
                "iframe", "frame", "fencedframe" -> return TYPE_SUBDOCUMENT
                "script", "worker", "sharedworker", "serviceworker" -> return TYPE_SCRIPT
                "image" -> return TYPE_IMAGE
                "style" -> return TYPE_STYLESHEET
                "font" -> return TYPE_FONT
                "audio", "video", "track" -> return TYPE_MEDIA
                "embed", "object" -> return TYPE_OBJECT
            }
            val path = url.substringBefore('?').substringBefore('#').lowercase()
            val ext = path.substringAfterLast('.', "")
            when (ext) {
                "js", "mjs" -> return TYPE_SCRIPT
                "css" -> return TYPE_STYLESHEET
                "png", "jpg", "jpeg", "gif", "webp", "svg", "ico", "avif", "bmp" -> return TYPE_IMAGE
                "woff", "woff2", "ttf", "otf", "eot" -> return TYPE_FONT
                "mp4", "webm", "m3u8", "mp3", "ogg", "m4s", "ts" -> return TYPE_MEDIA
                "html", "htm" -> return TYPE_SUBDOCUMENT
            }
            val a = accept?.lowercase() ?: ""
            if (a.startsWith("image/") || a.contains("image/webp") || a.contains("image/avif")) return TYPE_IMAGE
            if (a.contains("text/css")) return TYPE_STYLESHEET
            if (a.contains("text/html")) return TYPE_SUBDOCUMENT
            return SCRIPTISH
        }

        private val GENERIC_UNSAFE = Regex("[\\u0000-\\u001f]")

        private fun isSeparator(c: Char): Boolean =
            !(c in 'a'..'z' || c in '0'..'9' || c == '_' || c == '-' || c == '.' || c == '%')

        private fun isAlnum(c: Char): Boolean = c in 'a'..'z' || c in '0'..'9'

        private fun hostEndOf(url: String, hostStart: Int): Int {
            var i = hostStart
            while (i < url.length) {
                val ch = url[i]
                if (ch == '/' || ch == '?' || ch == '#') break
                i++
            }
            return i
        }

        fun parse(texts: Iterable<String>): Compiled {
            // $badfilter pre-pass: collect the rule texts that a later rule cancels.
            val bad = HashSet<String>()
            for (text in texts) {
                if (!text.contains("badfilter")) continue
                for (raw in text.lineSequence()) {
                    if (!raw.contains("badfilter")) continue
                    val l = raw.trim()
                    val i = l.lastIndexOf('$')
                    if (i < 0) continue
                    val opts = l.substring(i + 1).split(',').filter { it.isNotEmpty() && it != "badfilter" }
                    bad.add(l.substring(0, i) + (if (opts.isEmpty()) "" else "$" + opts.joinToString(",")))
                }
            }
            val importantIdx = HashMap<String, MutableList<NetRule>>()
            val importantLoose = ArrayList<NetRule>()
            val extSite = HashMap<String, MutableList<String>>()
            val extGeneric = ArrayList<String>()
            val blockedHosts = HashSet<String>()
            val blocked3p = HashSet<String>()
            val exceptionHosts = HashSet<String>()
            val documentExceptions = HashSet<String>()
            val blockIdx = HashMap<String, MutableList<NetRule>>()
            val blockLoose = ArrayList<NetRule>()
            val excIdx = HashMap<String, MutableList<NetRule>>()
            val excLoose = ArrayList<NetRule>()
            val generic = ArrayList<GenericSelector>()
            val genericSeen = HashSet<String>()
            val site = HashMap<String, MutableList<String>>()
            val selectorExceptions = HashMap<String, MutableSet<String>>()
            var count = 0

            for (text in texts) {
                for (raw in text.lineSequence()) {
                    val line = raw.trim()
                    if (line.isEmpty() || line.startsWith("!") || line.startsWith("[")) continue
                    if (bad.isNotEmpty() && (bad.contains(line) || line.contains("badfilter"))) continue

                    // Cosmetic exceptions first: "#@#" contains "##"-like text only partly.
                    val exIdx = line.indexOf("#@#")
                    if (exIdx >= 0) {
                        val domains = line.substring(0, exIdx)
                        val selector = line.substring(exIdx + 3).trim()
                        if (selector.isNotEmpty()) {
                            val set = selectorExceptions.getOrPut(selector) { HashSet() }
                            if (domains.isEmpty()) set.add("*")
                            else domains.split(',').map { it.trim().lowercase() }
                                .filter { it.isNotEmpty() && !it.startsWith("~") }.forEach { set.add(it) }
                        }
                        continue
                    }
                    if (line.contains("#?#") || line.contains("#$#") || line.contains("#%#")) continue

                    val cosmIdx = line.indexOf("##")
                    if (cosmIdx >= 0) {
                        val domains = line.substring(0, cosmIdx)
                        val selector = line.substring(cosmIdx + 2).trim()
                        if (selector.isEmpty()) continue
                        if (isExtendedOk(selector)) {
                            val inc = domains.split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() && !it.startsWith("~") }
                            if (inc.isNotEmpty()) { for (d in inc) site2(extSite, d).add(selector) }
                            else if (domains.isEmpty() && extGeneric.size < 150) extGeneric.add(selector)
                            continue
                        }
                        if (!cosmeticOk(selector)) continue
                        if (domains.isEmpty()) {
                            if (genericSeen.add(selector)) generic.add(GenericSelector(selector, null))
                            count++
                        } else {
                            val inc = ArrayList<String>()
                            val exc = ArrayList<String>()
                            for (d in domains.split(',')) {
                                val dd = d.trim().lowercase()
                                if (dd.isEmpty()) continue
                                if (dd.startsWith("~")) exc.add(dd.substring(1)) else inc.add(dd)
                            }
                            if (inc.isNotEmpty()) {
                                for (d in inc) site.getOrPut(d) { ArrayList() }.add(selector)
                                count++
                            } else if (exc.isNotEmpty()) {
                                if (genericSeen.add(selector + "|" + exc.joinToString(","))) {
                                    generic.add(GenericSelector(selector, exc.toTypedArray()))
                                }
                                count++
                            }
                        }
                        continue
                    }

                    // ---- network rule ----
                    var rule = line
                    var exception = false
                    if (rule.startsWith("@@")) {
                        exception = true
                        rule = rule.substring(2)
                    }
                    var options = ""
                    val optIdx = rule.lastIndexOf('$')
                    // "$" inside a regex or pattern end; only treat as options when what follows looks like options
                    if (optIdx >= 0 && looksLikeOptions(rule.substring(optIdx + 1))) {
                        options = rule.substring(optIdx + 1).lowercase()
                        rule = rule.substring(0, optIdx)
                    }
                    // regex rules and empty patterns are not supported
                    if (rule.isEmpty() || (rule.startsWith("/") && rule.endsWith("/") && rule.length > 2)) continue

                    var thirdParty = 0
                    var typeInclude = 0
                    var typeExclude = 0
                    var include: Array<String>? = null
                    var exclude: Array<String>? = null
                    var skip = false
                    var important = false
                    if (options.isNotEmpty()) {
                        for (opt in options.split(',')) {
                            val o = opt.trim()
                            if (o.isEmpty()) continue
                            when {
                                o == "third-party" || o == "3p" -> thirdParty = 1
                                o == "~third-party" || o == "~3p" || o == "first-party" || o == "1p" -> thirdParty = 2
                                o == "match-case" -> {}
                                o == "important" -> important = true
                                o.startsWith("domain=") -> {
                                    val inc = ArrayList<String>()
                                    val exc = ArrayList<String>()
                                    for (d in o.substring(7).split('|')) {
                                        if (d.isEmpty()) continue
                                        if (d.startsWith("~")) exc.add(d.substring(1)) else inc.add(d)
                                    }
                                    if (inc.isNotEmpty()) include = inc.toTypedArray()
                                    if (exc.isNotEmpty()) exclude = exc.toTypedArray()
                                }
                                o.startsWith("~") && TYPE_NAMES.containsKey(o.substring(1)) -> typeExclude = typeExclude or TYPE_NAMES.getValue(o.substring(1))
                                TYPE_NAMES.containsKey(o) -> typeInclude = typeInclude or TYPE_NAMES.getValue(o)
                                else -> skip = true
                            }
                            if (skip) break
                            val base = o.substringBefore('=')
                            if (base in UNSUPPORTED_OPTIONS) { skip = true; break }
                        }
                    }
                    if (skip) continue

                    var types = 0
                    if (typeInclude != 0) types = typeInclude
                    if (typeExclude != 0) types = (if (types == 0) TYPE_ANY else types) and typeExclude.inv()
                    if ((typeInclude != 0 || typeExclude != 0) && types == 0) continue

                    // @@||site^$document: whole site allowed
                    if (exception && (typeInclude and TYPE_DOCUMENT) != 0) {
                        val h = pureHost(rule)
                        if (h != null) documentExceptions.add(h)
                        continue
                    }
                    // a rule that only targets documents on the main frame is not a sub-resource rule
                    if (types == TYPE_DOCUMENT && !exception) {
                        // keep: used for main-frame / popup navigation checks
                    }

                    val host = pureHost(rule)
                    val plain = host != null && types == 0 && include == null && exclude == null && !important
                    if (plain && thirdParty == 0) {
                        if (exception) exceptionHosts.add(host!!) else blockedHosts.add(host!!)
                        count++
                        continue
                    }
                    if (plain && thirdParty == 1 && !exception) {
                        blocked3p.add(host!!)
                        count++
                        continue
                    }

                    val net = compileRule(rule, thirdParty, types, include, exclude) ?: continue
                    val token = bestToken(net)
                    if (important && !exception) {
                        if (token == null) importantLoose.add(net) else importantIdx.getOrPut(token) { ArrayList(2) }.add(net)
                        count++
                        continue
                    }
                    val index = if (exception) excIdx else blockIdx
                    val loose = if (exception) excLoose else blockLoose
                    if (token == null) loose.add(net) else index.getOrPut(token) { ArrayList(2) }.add(net)
                    count++
                }
            }
            return Compiled(
                blockedHosts, blocked3p, exceptionHosts, documentExceptions,
                blockIdx, blockLoose, excIdx, excLoose,
                generic, site, selectorExceptions, count,
                importantIdx, importantLoose, extSite, extGeneric,
            )
        }

        private fun site2(m: HashMap<String, MutableList<String>>, d: String): MutableList<String> =
            m.getOrPut(d) { ArrayList() }

        /** :has-text(...) / :upward(...) selectors that the in-page runner can evaluate. */
        private fun isExtendedOk(sel: String): Boolean {
            if (sel.length > 300) return false
            if (!sel.contains(":has-text(") && !sel.contains(":upward(")) return false
            for (bad in listOf(":-abp-", ":xpath", ":matches-", ":remove(", ":style(", "+js(", ":min-text", ":watch-attr",
                ":others", ":nth-ancestor", ":contains(", ":if(", ":if-not(", "{", "}", "<", "\\0")) if (sel.contains(bad)) return false
            return !GENERIC_UNSAFE.containsMatchIn(sel)
        }

        private fun looksLikeOptions(s: String): Boolean {
            if (s.isEmpty()) return false
            for (ch in s) {
                if (!(ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' || ch == '-' || ch == '_' ||
                        ch == ',' || ch == '=' || ch == '|' || ch == '~' || ch == '.' || ch == ':')) return false
            }
            return true
        }

        private fun cosmeticOk(selector: String): Boolean {
            if (selector.length > 300) return false
            for (bad in UNSUPPORTED_COSMETIC) if (selector.contains(bad)) return false
            if (GENERIC_UNSAFE.containsMatchIn(selector)) return false
            return true
        }

        /** "||host^" or "||host" with nothing else: returns the host, else null. */
        private fun pureHost(rule: String): String? {
            if (!rule.startsWith("||")) return null
            var h = rule.substring(2)
            if (h.endsWith("^")) h = h.substring(0, h.length - 1)
            if (h.isEmpty() || !h.contains('.')) return null
            for (ch in h) {
                if (!(ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' || ch == '.' || ch == '-')) return null
            }
            return h.lowercase()
        }

        private fun compileRule(
            pattern: String, thirdParty: Int, types: Int,
            include: Array<String>?, exclude: Array<String>?,
        ): NetRule? {
            var p = pattern.lowercase()
            var anchorHost = false
            var anchorStart = false
            var anchorEnd = false
            if (p.startsWith("||")) { anchorHost = true; p = p.substring(2) }
            else if (p.startsWith("|")) { anchorStart = true; p = p.substring(1) }
            if (p.endsWith("|")) { anchorEnd = true; p = p.substring(0, p.length - 1) }
            if (p.startsWith("*")) { anchorHost = false; anchorStart = false }
            if (p.endsWith("*")) anchorEnd = false
            val segs = p.split('*').filter { it.isNotEmpty() }
            if (segs.isEmpty()) return null
            // a bare "^" or tiny patterns would match nearly everything
            if (segs.size == 1 && segs[0].length < 3 && !anchorHost) return null
            return NetRule(segs.toTypedArray(), anchorHost, anchorStart, anchorEnd, thirdParty, types, include, exclude)
        }

        /** Longest alphanumeric run that a matching URL must contain as a whole token. */
        private fun bestToken(rule: NetRule): String? {
            var best: String? = null
            val last = rule.segments.size - 1
            for ((si, seg) in rule.segments.withIndex()) {
                var i = 0
                while (i < seg.length) {
                    if (!isAlnum(seg[i])) { i++; continue }
                    var j = i
                    while (j < seg.length && isAlnum(seg[j])) j++
                    val leftOk = i > 0 || (si == 0 && (rule.anchorHost || rule.anchorStart))
                    val rightOk = j < seg.length || (si == last && rule.anchorEnd)
                    if (leftOk && rightOk && j - i >= 3 && (best == null || j - i > best.length)) {
                        best = seg.substring(i, j)
                    }
                    i = j
                }
            }
            return best
        }

        private fun anyRuleMatches(
            index: Map<String, List<NetRule>>, loose: List<NetRule>, url: String,
            hostStart: Int, hostEnd: Int, pageHost: String?, reqHost: String, possibleTypes: Int,
        ): Boolean {
            var i = 0
            val n = url.length
            while (i < n) {
                if (!isAlnum(url[i])) { i++; continue }
                var j = i
                while (j < n && isAlnum(url[j])) j++
                if (j - i >= 3) {
                    val list = index[url.substring(i, j)]
                    if (list != null) {
                        for (r in list) if (ruleApplies(r, url, hostStart, hostEnd, pageHost, reqHost, possibleTypes)) return true
                    }
                }
                i = j
            }
            for (r in loose) if (ruleApplies(r, url, hostStart, hostEnd, pageHost, reqHost, possibleTypes)) return true
            return false
        }

        private fun ruleApplies(
            r: NetRule, url: String, hostStart: Int, hostEnd: Int,
            pageHost: String?, reqHost: String, possibleTypes: Int,
        ): Boolean {
            if (r.types != 0 && (r.types and possibleTypes) == 0) return false
            if (r.includeDomains != null) {
                if (pageHost == null || r.includeDomains.none { hostMatches(pageHost, it) }) return false
            }
            if (r.excludeDomains != null && pageHost != null && r.excludeDomains.any { hostMatches(pageHost, it) }) return false
            if (r.thirdParty != 0) {
                val third = isThirdParty(pageHost, reqHost)
                if (r.thirdParty == 1 && !third) return false
                if (r.thirdParty == 2 && third) return false
            }
            return patternMatches(r, url, hostStart, hostEnd)
        }

        fun patternMatches(r: NetRule, url: String, hostStart: Int, hostEnd: Int): Boolean {
            val segs = r.segments
            var pos = 0
            var si = 0
            if (r.anchorHost) {
                var p = hostStart
                var found = -1
                while (p < hostEnd) {
                    val e = segMatchAt(url, p, segs[0])
                    if (e >= 0) { found = e; break }
                    val dot = url.indexOf('.', p)
                    if (dot < 0 || dot >= hostEnd) break
                    p = dot + 1
                }
                if (found < 0) return false
                pos = found
                si = 1
            } else if (r.anchorStart) {
                val e = segMatchAt(url, 0, segs[0])
                if (e < 0) return false
                pos = e
                si = 1
            }
            while (si < segs.size) {
                val seg = segs[si]
                val lastSeg = si == segs.size - 1
                val e = if (lastSeg && r.anchorEnd) findEndAnchored(url, pos, seg) else findSeg(url, pos, seg)
                if (e < 0) return false
                pos = e
                si++
            }
            if (r.anchorEnd && pos != url.length) return false
            return true
        }

        private fun segMatchAt(url: String, p: Int, seg: String): Int {
            var i = p
            for (c in seg) {
                if (c == '^') {
                    if (i == url.length) continue
                    if (isSeparator(url[i])) i++ else return -1
                } else {
                    if (i >= url.length || url[i] != c) return -1
                    i++
                }
            }
            return i
        }

        private fun findSeg(url: String, from: Int, seg: String): Int {
            if (seg.indexOf('^') < 0) {
                val idx = url.indexOf(seg, from)
                return if (idx < 0) -1 else idx + seg.length
            }
            var q = from
            while (q <= url.length) {
                val e = segMatchAt(url, q, seg)
                if (e >= 0) return e
                q++
            }
            return -1
        }

        private fun findEndAnchored(url: String, from: Int, seg: String): Int {
            if (seg.indexOf('^') < 0) {
                val q = url.length - seg.length
                return if (q >= from && url.startsWith(seg, q)) url.length else -1
            }
            var q = from
            while (q <= url.length) {
                val e = segMatchAt(url, q, seg)
                if (e == url.length) return e
                q++
            }
            return -1
        }

        /** True when [host] equals [domain] or is a subdomain of it. */
        fun hostMatches(host: String, domain: String): Boolean =
            host == domain || host.endsWith(".$domain")

        /** Host suffix match: walks up parent domains (a.b.c -> b.c -> c). */
        fun matches(set: Set<String>, host: String): Boolean {
            var h: String? = host
            while (h != null) {
                if (set.contains(h)) return true
                val dot = h.indexOf('.')
                h = if (dot >= 0) h.substring(dot + 1) else null
            }
            return false
        }

        /** Extract the host from a URL without android.net.Uri (JVM-testable). */
        fun hostOf(url: String?): String? {
            url ?: return null
            val schemeIdx = url.indexOf("://")
            if (schemeIdx < 0) return null
            var rest = url.substring(schemeIdx + 3)
            val endIdx = rest.indexOfFirst { it == '/' || it == '?' || it == '#' }
            if (endIdx >= 0) rest = rest.substring(0, endIdx)
            val atIdx = rest.lastIndexOf('@')
            if (atIdx >= 0) rest = rest.substring(atIdx + 1)
            var host = rest
            val portIdx = host.indexOf(':')
            if (portIdx >= 0) host = host.substring(0, portIdx)
            host = host.trimEnd('.').lowercase()
            return host.ifEmpty { null }
        }

        // Common second-level public suffixes; good enough for a third-party heuristic.
        private val SECOND_LEVEL_SUFFIXES = setOf(
            "co.uk", "org.uk", "ac.uk", "co.at", "or.at", "ac.at", "com.au", "net.au",
            "co.jp", "or.jp", "com.br", "com.mx", "com.cn", "com.tr", "co.in", "co.nz"
        )

        /** Registrable-domain guess: last two labels, three for known SLDs. */
        fun registrableDomain(host: String?): String? {
            host ?: return null
            val labels = host.split('.')
            if (labels.size <= 2) return host
            val lastTwo = labels.takeLast(2).joinToString(".")
            return if (lastTwo in SECOND_LEVEL_SUFFIXES && labels.size >= 3) {
                labels.takeLast(3).joinToString(".")
            } else lastTwo
        }

        fun isThirdParty(pageHost: String?, requestHost: String): Boolean {
            pageHost ?: return true
            val pageReg = registrableDomain(pageHost) ?: return true
            val reqReg = registrableDomain(requestHost) ?: return true
            return pageReg != reqReg
        }

        private fun jsQuote(s: String): String {
            val out = StringBuilder(s.length + 2)
            out.append('"')
            for (ch in s) {
                when (ch) {
                    '"' -> out.append("\\\"")
                    '\\' -> out.append("\\\\")
                    '\n' -> out.append("\\n")
                    '\r' -> out.append("\\r")
                    '\u2028' -> out.append("\\u2028")
                    '\u2029' -> out.append("\\u2029")
                    else -> out.append(ch)
                }
            }
            out.append('"')
            return out.toString()
        }
    }
}
