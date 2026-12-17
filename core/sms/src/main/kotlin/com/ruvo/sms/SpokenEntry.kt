package com.ruvo.sms

import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale

/**
 * What someone said (or typed) in Quick add, read into the form's fields. Nothing is saved from here: the sheet
 * fills its form and the person confirms.
 */
data class SpokenEntry(
    val heard: String,
    /** In paise; null when no amount was heard. */
    val amount: Long?,
    /** True for money in, false for a spend, null when the words don't say (the sheet keeps its own choice). */
    val incoming: Boolean?,
    /** One of the categories offered, or null (money in, or only an amount was heard). */
    val category: String?,
    /** For a spend, what it was ("Chai"); for money in, who it came from ("Mummy"). May be empty. */
    val what: String,
    /** Money from home between paydays: Top-up from home. */
    val topUp: Boolean,
    /** "One-off", "one time", "ek baar": left out of the usual day. */
    val oneOff: Boolean,
    /** A planned payment such as rent, fees or an EMI: the Fixed bucket. */
    val fixed: Boolean,
    /** "Split with Riya and Kabir". [sharedWith] may be empty when only "split" was said. */
    val shared: Boolean,
    val sharedWith: List<String>,
)

/**
 * Reads a spoken money line in English, Hindi (Devanagari), Hinglish in Latin letters, or any mix:
 * "Spent 250 on lunch", "चाय पर 50 रुपये", "mummy ne 2000 bheje", "डेढ़ सौ का पेट्रोल", "dinner 900 split with Riya".
 * Plain Kotlin, no network: the phone's speech service turns the voice into words, and this reads the words.
 */
object SpokenEntryParser {

    val DEFAULT_CATEGORIES = listOf("Food", "Transport", "Groceries", "Shopping", "Entertainment", "Education", "Bills", "Other")

    fun parse(text: String, categories: List<String> = DEFAULT_CATEGORIES): SpokenEntry {
        val toks = tokens(text)
        val words = toks.map { it.norm }
        val n = toks.size
        val used = BooleanArray(n)

        // Phrases that would otherwise be misread: "one off" (not ₹1), "jeb kharch" (pocket money, not a spend).
        var oneOff = false
        var pocket = false
        var saidTopUp = false
        for (i in 0 until n) {
            val w = words[i]
            val pair = if (i + 1 < n) w to words[i + 1] else null
            if (w == "oneoff" || w == "onetime") { oneOff = true; used[i] = true }
            if (w == "topup") { saidTopUp = true; used[i] = true }
            if (pair != null && !used[i]) {
                if (pair in ONE_OFF_PAIRS) { oneOff = true; used[i] = true; used[i + 1] = true }
                else if (pair in POCKET_PAIRS) { pocket = true; used[i] = true; used[i + 1] = true }
                else if (pair == ("top" to "up")) { saidTopUp = true; used[i] = true; used[i + 1] = true }
            }
        }

        // The amount: the number said next to "rupees" or ₹ if any, else one with hundred/thousand/lakh, else the largest.
        val phrases = numberPhrases(words, used)
        val best = phrases.filter { it.nearCurrency(words) }.maxByOrNull { it.value }
            ?: phrases.filter { it.hasMultiplier }.maxByOrNull { it.value }
            ?: phrases.maxByOrNull { it.value }
        best?.let { for (i in it.start..it.end) used[i] = true }
        for (i in 0 until n) if (words[i] in CURRENCY) used[i] = true

        // Split with friends: "split with Riya and Kabir", "Riya aur Kabir ke saath ... split".
        val sharedWith = mutableListOf<String>()
        val splitAt = (0 until n).filter { !used[it] && words[it] in SPLIT }
        val shared = splitAt.isNotEmpty()
        if (shared) {
            splitAt.forEach { used[it] = true }
            fun takeName(j: Int): Boolean {
                val w = words[j]
                if (used[j] || isNumberish(w) || w in STOP || w in KEYWORDS) return false
                if (w !in GENERIC_FRIENDS) sharedWith += capital(toks[j].raw)
                used[j] = true
                return true
            }
            (0 until n).firstOrNull { !used[it] && words[it] == "with" }?.let { w ->
                used[w] = true
                var j = w + 1
                while (j < n) {
                    if (words[j] in AND && !used[j]) { used[j] = true; j++; continue }
                    if (!takeName(j)) break
                    j++
                }
            }
            (2 until n).firstOrNull { !used[it] && words[it] in SAATH && words[it - 1] in KE }?.let { s ->
                used[s] = true; used[s - 1] = true
                val back = mutableListOf<String>()
                var j = s - 2
                while (j >= 0) {
                    if (words[j] in AND && !used[j]) { used[j] = true; j--; continue }
                    val before = sharedWith.size
                    if (!takeName(j)) break
                    if (sharedWith.size > before) back += sharedWith.removeAt(sharedWith.lastIndex)
                    j--
                }
                sharedWith += back.reversed()
            }
        }

        val live = (0 until n).filter { !used[it] }
        fun has(set: Set<String>) = live.any { words[it] in set }
        val cat = category(words, live, categories)

        // Money in or out. Clear verbs first ("received", "मिले", "spent", "खर्च"), then who gave to whom.
        val self = has(SELF)
        val neName = live.firstOrNull { words[it] in NE && it > 0 && words[it - 1] !in SELF && words[it - 1] !in STOP && !isNumberish(words[it - 1]) && !used[it - 1] }?.minus(1)
        val family = live.firstOrNull { words[it] in FAMILY }
        val billCame = cat?.first == "Bills" && !has(NOUNS_IN) && live.none { words[it] in VERBS_IN && words[it] !in COME }
        var score = 0
        if ((has(IN_WORDS) && !billCame) || pocket || saidTopUp) score += 2
        if (has(OUT_WORDS)) score -= 2
        if (billCame && has(COME)) score -= 2 // "बिजली का बिल आया 800": the bill came, so money goes out
        if (has(GIVE_SEND)) score += when {
            self -> -2
            has(TO_ME) -> 2
            neName != null -> 2
            has(TO_OTHERS) -> -2
            family != null -> 2
            has(GIVE_HI) -> -1
            else -> 0
        }
        if (score == 0 && neName != null) score = 1
        if (score == 0 && has(GOT)) score = if (cat != null) -1 else 1
        if (score == 0 && family != null && cat == null) score = 1
        var incoming: Boolean? = when { score > 0 -> true; score < 0 -> false; else -> null }

        // Who it came from: "from Mom", "mummy se", "papa ne", or a family word anywhere.
        var from: List<Int> = emptyList()
        if (incoming == true) {
            live.firstOrNull { words[it] == "from" }?.let { f ->
                val names = mutableListOf<Int>()
                var j = f + 1
                while (j < n && names.size < 2) {
                    val w = words[j]
                    if (used[j] || isNumberish(w)) break
                    if (w in POSSESSIVE && names.isEmpty()) { used[j] = true; j++; continue }
                    if (w in STOP) break
                    names += j; j++
                }
                if (names.isNotEmpty()) { used[f] = true; from = names }
            }
            if (from.isEmpty() && neName != null) { used[neName + 1] = true; from = listOf(neName) }
            if (from.isEmpty()) live.firstOrNull { words[it] in SE && it > 0 && !used[it - 1] && words[it - 1] !in STOP && !isNumberish(words[it - 1]) }
                ?.let { used[it] = true; from = listOf(it - 1) }
            if (from.isEmpty() && family != null) from = listOf(family)
            from.forEach { used[it] = true }
        }
        val fromFamily = from.any { words[it] in FAMILY } || family != null
        val topUp = incoming == true && !has(SALARY) && (pocket || saidTopUp || fromFamily)

        // What it was: the words left, without the verbs and little words at either end.
        val rest = (0 until n).filter { !used[it] }.toMutableList()
        while (rest.isNotEmpty() && words[rest.first()] in STOP) rest.removeAt(0)
        while (rest.isNotEmpty() && words[rest.last()] in STOP) rest.removeAt(rest.lastIndex)
        val note = shorten(capital(rest.joinToString(" ") { toks[it].raw }))
        val fromName = from.joinToString(" ") { capital(toks[it].raw) }

        if (incoming == null && best != null && (cat != null || note.isNotBlank())) incoming = false
        val spendCategory = when {
            incoming == true -> null
            cat != null -> cat.first
            note.isNotBlank() -> categories.firstOrNull { it == "Other" } ?: categories.lastOrNull()
            else -> null
        }
        val what = when {
            incoming == true -> fromName.ifBlank { note }
            note.equals(spendCategory, ignoreCase = true) -> ""
            else -> note
        }
        return SpokenEntry(
            heard = text.trim(),
            amount = best?.value,
            incoming = incoming,
            category = spendCategory,
            what = what,
            topUp = topUp,
            oneOff = oneOff && incoming != true,
            fixed = incoming != true && cat?.second == true,
            shared = shared && incoming != true,
            sharedWith = if (incoming == true) emptyList() else sharedWith.distinct().take(8),
        )
    }

    /** The amount as the Amount field shows it: "250", "1250.50". */
    fun rupeesText(paise: Long): String = if (paise % 100 == 0L) (paise / 100).toString() else "%d.%02d".format(paise / 100, paise % 100)

    // ---------- words ----------

    private class Tok(val raw: String, val norm: String)

    private fun tokens(text: String): List<Tok> {
        var s = buildString { text.forEach { ch -> append(if (ch in '०'..'९') '0' + (ch - '०') else ch) } }
        s = s.replace(Regex("(?<=\\d),(?=\\d)"), "")
            .replace("'", "").replace("’", "")
            .replace("₹", " ₹ ").replace("/-", " ")
            .replace(Regex("[-–_/]"), " ")
            .replace(Regex("(?i)\\b(rs|inr)\\.?\\s*(?=\\d)")) { it.groupValues[1] + " " }
            .replace(Regex("(?i)(?<=\\d)(rs|rupees|rupee|inr)\\b")) { " " + it.groupValues[1] }
        return Regex("[\\p{L}\\p{M}\\p{Nd}.₹]+").findAll(s)
            .map { it.value.trim('.') }
            .filter { it.isNotEmpty() }
            .map { norm(it).let { n -> Tok(it, LOAN[n] ?: n) } }
            .toList()
    }

    /**
     * English words the phone writes in Devanagari when it hears Hindi ("स्पेंट", "विद"), read as the English word.
     * Food, places and apps already have their Devanagari spellings in the category lists below.
     */
    private val LOAN: Map<String, String> by lazy {
        mapOf(
            "स्पेंट" to "spent", "स्पेन्ट" to "spent", "पेड" to "paid", "बॉट" to "bought", "ऑर्डर" to "ordered", "रिसीव्ड" to "received",
            "रिसीव" to "received", "क्रेडिट" to "credited", "सेंट" to "sent", "सेन्ट" to "sent", "गॉट" to "got", "विद" to "with",
            "फ्रॉम" to "from", "एंड" to "and", "ऑन" to "on", "फॉर" to "for", "स्प्लिट" to "split", "शेयर" to "share", "शेयर्ड" to "shared",
            "रुपीस" to "rupees", "रुपीज" to "rupees", "मॉम" to "mom", "डैड" to "dad", "वन" to "one", "ऑफ" to "off", "टाइम" to "time",
        ).mapKeys { norm(it.key) }
    }

    /** Lower case, and Devanagari spelled one way: no nukta (ज़ = ज), and ँ written as ं. */
    private fun norm(s: String): String = buildString {
        for (ch in s.lowercase(Locale.ROOT)) when (ch) {
            '़' -> {}
            'ँ' -> append('ं')
            in 'क़'..'य़' -> append("कखगजडढफय"[ch - 'क़'])
            else -> append(ch)
        }
    }

    private fun capital(s: String): String = s.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }

    private fun shorten(s: String): String {
        if (s.length <= 40) return s
        val cut = s.take(40)
        return cut.substringBeforeLast(' ', cut).trim()
    }

    private fun category(words: List<String>, live: List<Int>, categories: List<String>): Pair<String, Boolean>? {
        // Their own categories first ("Gym", "Gifts"), then shops and apps, then everyday words, then weak words.
        val joined = " " + live.joinToString(" ") { words[it] } + " "
        for (c in categories) if (c !in DEFAULT_CATEGORIES && " ${norm(c)} " in joined) return c to false
        // In the order said, so "auto to college" is Transport and "uber to college" is too.
        for (i in live) {
            merchant(words[i])?.let { return offered(it, categories) to false }
            KEYWORDS[words[i]]?.let { return offered(it, categories) to (words[i] in FIXED_WORDS) }
        }
        // Names said as two words: "big basket", "chai point".
        for (k in 0 until live.size - 1) merchant(words[live[k]] + words[live[k + 1]], exact = true)?.let { return offered(it, categories) to false }
        for (i in live) WEAK[words[i]]?.let { return offered(it, categories) to false }
        return null
    }

    private fun offered(name: String, categories: List<String>): String = when {
        name in categories -> name
        name == "Subscriptions" && "Entertainment" in categories -> "Entertainment"
        "Other" in categories -> "Other"
        else -> categories.lastOrNull() ?: name
    }

    /** A shop or app from the SMS dictionary, said as a word: "swiggy", "uber's", "blinkit". */
    private fun merchant(word: String, exact: Boolean = false): String? {
        val w = word.filter { it in 'a'..'z' || it in '0'..'9' }
        if (w.length < 2 || w.all { it.isDigit() }) return null
        for ((raw, entry) in MerchantDictionary.BUILT_IN) {
            val needle = raw.removePrefix("^")
            val hit = w == needle || (!exact && needle.length >= 4 && w.startsWith(needle) && w.length - needle.length <= 2)
            if (hit) return entry.category
        }
        return null
    }

    // ---------- numbers ----------

    private class Phrase(val start: Int, val end: Int, val value: Long, val hasMultiplier: Boolean) {
        fun nearCurrency(words: List<String>) = words.getOrNull(start - 1) in CURRENCY || words.getOrNull(end + 1) in CURRENCY
    }

    private enum class Kind { UNIT, TENS, MULT, MOD }

    private fun isNumberish(w: String) = unitValue(w, "sau") != null || w in MULT || w in MODIFIER || K_SUFFIX.matches(w)

    /** One number word or figure, in paise. Words that are also ordinary words count only before sau/hazaar or rupees. */
    private fun unitValue(w: String, next: String?): Long? {
        if (DIGITS.matches(w)) return runCatching { BigDecimal(w).movePointRight(2).setScale(0, RoundingMode.DOWN).longValueExact() }.getOrNull()
        val sure = next != null && (next in MULT || next in CURRENCY)
        EN_UNITS[w]?.let { return it * 100L }
        EN_TENS[w]?.let { return it * 100L }
        HI_NUMS[w]?.let { return if (w in HI_SHY && !sure) null else it * 100L }
        HI_LATIN[w]?.let { return if (sure) it * 100L else null }
        FRACTION[w]?.let { return if (next != null && next in MULT) it else null }
        return null
    }

    private fun numberPhrases(words: List<String>, used: BooleanArray): List<Phrase> {
        val out = mutableListOf<Phrase>()
        var active = false
        var start = 0; var end = 0
        var total = 0L; var current = 0L; var pending = 0L
        var kind = Kind.UNIT; var scale = 1L; var hasMult = false
        fun close() {
            if (active && total + current > 0) out += Phrase(start, end, total + current, hasMult)
            active = false; total = 0; current = 0; pending = 0; hasMult = false
        }
        fun begin(i: Int) { close(); active = true; start = i; end = i }
        for (i in words.indices) {
            if (used[i]) { close(); continue }
            val w = words[i]
            val next = words.getOrNull(i + 1)?.takeIf { i + 1 < used.size && !used[i + 1] }
            val k = K_SUFFIX.matchEntire(w)
            val unit = unitValue(w, next)
            val mod = MODIFIER[w]?.takeIf { next != null && (next in MULT || unitValue(next, words.getOrNull(i + 2)) != null) }
            when {
                k != null -> {
                    val v = runCatching { BigDecimal(k.groupValues[1]).movePointRight(2).setScale(0, RoundingMode.DOWN).longValueExact() }.getOrNull() ?: 0
                    begin(i); total = v * 1000; kind = Kind.MULT; scale = 1000; hasMult = true
                }
                mod != null -> { begin(i); pending = mod; kind = Kind.MOD }
                unit != null -> {
                    val joins = active && (
                        kind == Kind.MOD ||
                            (kind == Kind.MULT && unit < scale * 100) ||
                            (kind == Kind.TENS && w in EN_UNITS && unit in 100..900)
                        )
                    if (joins) current += unit + pending else { begin(i); current = unit + pending }
                    pending = 0; end = i
                    kind = if (w in EN_TENS) Kind.TENS else Kind.UNIT
                }
                w in MULT && (w != "k" || active) -> {
                    if (!active) begin(i)
                    val mult = MULT.getValue(w)
                    val base = if (current == 0L) 100L + pending else current
                    pending = 0
                    if (mult == 100L) current = base * 100 else { total += base * mult; current = 0 }
                    kind = Kind.MULT; scale = mult; hasMult = true; end = i
                }
                w in AND && active && kind == Kind.MULT && next != null && unitValue(next, words.getOrNull(i + 2)) != null -> {}
                else -> close()
            }
        }
        close()
        return out
    }

    // ---------- word lists (written naturally, compared after norm) ----------

    private fun set(vararg w: String): Set<String> = w.map { norm(it) }.toSet()
    private fun pairs(vararg p: Pair<String, String>): Set<Pair<String, String>> = p.map { norm(it.first) to norm(it.second) }.toSet()

    private val DIGITS = Regex("^\\d{1,12}(\\.\\d+)?$")
    private val K_SUFFIX = Regex("^(\\d{1,9}(?:\\.\\d+)?)k$")

    private val EN_UNITS = listOf("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve",
        "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen").withIndex().associate { it.value to it.index }
    private val EN_TENS = mapOf("twenty" to 20, "thirty" to 30, "forty" to 40, "fourty" to 40, "fifty" to 50, "sixty" to 60, "seventy" to 70, "eighty" to 80, "ninety" to 90)

    /** एक to निन्यानवे: every Hindi number to 99 is its own word. */
    private val HI_NUMS: Map<String, Int> = listOf(
        "एक", "दो", "तीन", "चार", "पांच", "छह", "सात", "आठ", "नौ", "दस",
        "ग्यारह", "बारह", "तेरह", "चौदह", "पंद्रह", "सोलह", "सत्रह", "अठारह", "उन्नीस", "बीस",
        "इक्कीस", "बाईस", "तेईस", "चौबीस", "पच्चीस", "छब्बीस", "सत्ताईस", "अट्ठाईस", "उनतीस", "तीस",
        "इकतीस", "बत्तीस", "तैंतीस", "चौंतीस", "पैंतीस", "छत्तीस", "सैंतीस", "अड़तीस", "उनतालीस", "चालीस",
        "इकतालीस", "बयालीस", "तैंतालीस", "चवालीस", "पैंतालीस", "छियालीस", "सैंतालीस", "अड़तालीस", "उनचास", "पचास",
        "इक्यावन", "बावन", "तिरपन", "चौवन", "पचपन", "छप्पन", "सत्तावन", "अट्ठावन", "उनसठ", "साठ",
        "इकसठ", "बासठ", "तिरसठ", "चौंसठ", "पैंसठ", "छियासठ", "सड़सठ", "अड़सठ", "उनहत्तर", "सत्तर",
        "इकहत्तर", "बहत्तर", "तिहत्तर", "चौहत्तर", "पचहत्तर", "छिहत्तर", "सतहत्तर", "अठहत्तर", "उन्यासी", "अस्सी",
        "इक्यासी", "बयासी", "तिरासी", "चौरासी", "पचासी", "छियासी", "सत्तासी", "अट्ठासी", "नवासी", "नब्बे",
        "इक्यानवे", "बानवे", "तिरानवे", "चौरानवे", "पचानवे", "छियानवे", "सत्तानवे", "अट्ठानवे", "निन्यानवे",
    ).withIndex().associate { norm(it.value) to it.index + 1 } + mapOf(norm("पाँच") to 5, norm("छः") to 6, norm("छे") to 6, norm("पन्द्रह") to 15)
    /** "एक" and "दो" are also "a" and "give", so they count only before सौ/हज़ार or रुपये. */
    private val HI_SHY = set("एक", "दो")
    private val HI_LATIN = mapOf(
        "ek" to 1, "do" to 2, "teen" to 3, "char" to 4, "chaar" to 4, "paanch" to 5, "panch" to 5, "chhe" to 6, "chhah" to 6, "saat" to 7,
        "aath" to 8, "nau" to 9, "das" to 10, "gyarah" to 11, "barah" to 12, "baarah" to 12, "pandrah" to 15, "bees" to 20, "pachees" to 25,
        "pachchees" to 25, "pachis" to 25, "tees" to 30, "chalis" to 40, "chaalis" to 40, "pachas" to 50, "pachaas" to 50, "sattar" to 70,
        "assi" to 80, "nabbe" to 90,
    )
    /** डेढ़ (1½) and ढाई (2½), in paise, only before सौ/हज़ार. */
    private val FRACTION: Map<String, Long> = mapOf(norm("डेढ़") to 150L, "dedh" to 150L, "derh" to 150L, norm("ढाई") to 250L, "dhai" to 250L, "dhaai" to 250L)
    /** साढ़े (+½), सवा (+¼), पौने (−¼), in paise. */
    private val MODIFIER: Map<String, Long> = mapOf(norm("साढ़े") to 50L, "sadhe" to 50L, "saadhe" to 50L, "sarhe" to 50L, norm("सवा") to 25L, "sawa" to 25L, "sava" to 25L, norm("पौने") to -25L, "paune" to -25L, "pone" to -25L)
    private val MULT: Map<String, Long> = mapOf(
        "hundred" to 100L, "hundreds" to 100L, "sau" to 100L, norm("सौ") to 100L,
        "thousand" to 1000L, "thousands" to 1000L, "hazaar" to 1000L, "hazar" to 1000L, "hajar" to 1000L, "hazzar" to 1000L, norm("हज़ार") to 1000L, "k" to 1000L,
        "lakh" to 100_000L, "lakhs" to 100_000L, "lac" to 100_000L, "laakh" to 100_000L, norm("लाख") to 100_000L,
    )
    private val AND = set("and", "aur", "or", "और", "n")

    private val CURRENCY = set("₹", "rs", "inr", "rupees", "rupee", "rupaye", "rupaiye", "rupay", "rupye", "rupya", "bucks", "रुपये", "रुपए", "रुपया", "रूपये", "रूपए", "रु", "रुपय")
    private val ONE_OFF_PAIRS = pairs("one" to "off", "one" to "time", "ek" to "baar", "ek" to "bar", "एक" to "बार")
    private val POCKET_PAIRS = pairs("pocket" to "money", "jeb" to "kharch", "jeb" to "kharcha", "जेब" to "खर्च", "जेब" to "खर्चा")
    private val SPLIT = set("split", "splitted", "splitting", "shared", "share", "sharing", "divided", "baant", "baanta", "baante", "bant", "banta", "batwara", "बांटा", "बांटे", "बांट", "स्प्लिट", "शेयर")
    private val SAATH = set("saath", "sath", "साथ")
    private val KE = set("ke", "के")
    private val GENERIC_FRIENDS = set("friends", "friend", "dost", "doston", "dosto", "roommates", "roommate", "flatmates", "flatmate", "everyone", "sab", "sabke", "group", "gang", "दोस्त", "दोस्तों", "सब", "सबके")

    private val VERBS_IN = set(
        "received", "receive", "recieved", "credited", "earned", "returned", "mile", "mila", "mili", "aaye", "aaya", "aayi", "aai", "aye", "aya", "jama",
        "lautaye", "lautaya", "lautai", "wapas", "vapas", "मिले", "मिला", "मिली", "आए", "आये", "आया", "आई", "जमा", "लौटाए", "लौटाया", "वापस",
    )
    private val COME = set("aaye", "aaya", "aayi", "aai", "aye", "aya", "आए", "आये", "आया", "आई")
    private val NOUNS_IN = set("salary", "stipend", "refund", "refunded", "cashback", "income", "allowance", "सैलरी", "वेतन", "तनख्वाह", "रिफंड", "कैशबैक")
    private val IN_WORDS = VERBS_IN + NOUNS_IN
    private val SALARY = set("salary", "stipend", "internship", "freelance", "payday", "सैलरी", "वेतन", "तनख्वाह")
    private val OUT_WORDS = set(
        "spent", "spend", "spending", "paid", "pay", "bought", "buy", "purchased", "purchase", "ordered", "order", "debited",
        "kharch", "kharcha", "kharche", "kharchi", "kharida", "khareeda", "kharide", "khareede", "kharidi", "liya", "chukaye", "chukaya",
        "bhara", "bhare", "bhari", "lage", "laga", "gaye", "gaya",
        "खर्च", "खर्चा", "खर्चे", "खरीदा", "खरीदे", "खरीदी", "लिया", "चुकाए", "चुकाया", "भरा", "भरे", "भरी", "लगे", "लगा", "गए", "गया",
    )
    private val GIVE_SEND = set("gave", "give", "given", "sent", "send", "transferred", "transfer", "diye", "diya", "di", "bheje", "bheja", "bheji", "दिए", "दिये", "दिया", "दी", "भेजे", "भेजा", "भेजी")
    private val GIVE_HI = set("diye", "diya", "di", "दिए", "दिये", "दिया", "दी")
    private val TO_ME = set("me", "mujhe", "muje", "mujhko", "mereko", "मुझे", "मुझको")
    private val TO_OTHERS = set("to", "ko", "को")
    private val SELF = set("maine", "mene", "mainey", "main", "mai", "मैंने", "मैने", "मैं")
    private val NE = set("ne", "ने")
    private val SE = set("se", "से")
    private val GOT = set("got", "get", "gotten")
    private val POSSESSIVE = set("my", "meri", "mere", "मेरे", "मेरी")
    private val FAMILY = set(
        "mom", "mum", "mummy", "mumma", "mommy", "mother", "maa", "mamma", "dad", "daddy", "papa", "pappa", "father", "pitaji", "home", "ghar",
        "family", "parents", "bhaiya", "bhai", "brother", "didi", "sister", "behen", "nani", "dadi", "nana", "dada", "chacha", "chachi", "mama", "mami",
        "mausi", "bua", "मम्मी", "मम्मा", "माँ", "मां", "माता", "पापा", "पिताजी", "पिता", "घर", "भैया", "भाई", "दीदी", "बहन", "नानी", "दादी",
        "नाना", "दादा", "चाचा", "मामा", "मौसी", "बुआ", "परिवार",
    )

    /** Little words trimmed from either end of what it was. */
    private val STOP: Set<String> = set(
        "i", "ive", "im", "we", "just", "on", "for", "at", "in", "the", "a", "an", "of", "some", "today", "yesterday", "tonight", "now", "it", "was",
        "is", "worth", "total", "about", "around", "approx", "only", "from", "to", "with", "and", "add", "added", "note", "expense", "please", "ok",
        "okay", "um", "uh", "hey", "ka", "ki", "ke", "pe", "par", "mein", "me", "liye", "aaj", "kal", "abhi", "hai", "hain", "tha", "the", "thi",
        "wala", "wale", "waala", "wali", "hua", "hue", "yaar", "bas", "sirf", "lagbhag", "kiya", "kiye", "kar", "karke", "aur", "se", "ne", "ko",
        "का", "की", "के", "पे", "पर", "में", "लिए", "आज", "कल", "अभी", "है", "हैं", "था", "थे", "थी", "वाला", "वाले", "वाली", "हुआ", "हुए", "यार",
        "बस", "सिर्फ", "लगभग", "किया", "किए", "किये", "कर", "और", "से", "ने", "को", "मेरे", "मेरी",
    ) + VERBS_IN + OUT_WORDS + GIVE_SEND + SELF + TO_ME + GOT + CURRENCY + POSSESSIVE

    private val FOOD = set(
        "food", "lunch", "dinner", "breakfast", "brunch", "snack", "snacks", "chai", "tea", "coffee", "juice", "pizza", "burger", "burgers", "maggi",
        "momos", "momo", "samosa", "samose", "samosas", "biryani", "thali", "mess", "meal", "meals", "restaurant", "cafe", "khana", "khaana", "khane",
        "nashta", "naashta", "dosa", "idli", "sandwich", "icecream", "sweets", "mithai", "paratha", "parathe", "roti", "kfc", "mcd", "chaat",
        "panipuri", "golgappe", "vadapav", "poha", "coke", "pepsi", "drinks", "dominos",
        "खाना", "खाने", "चाय", "नाश्ता", "कॉफी", "लंच", "डिनर", "ब्रेकफास्ट", "समोसा", "समोसे", "पिज़्ज़ा", "पिज्जा", "बर्गर", "मैगी", "मोमोज़", "बिरयानी",
        "थाली", "कैंटीन", "मेस", "जूस", "मिठाई", "डोसा", "स्विगी", "ज़ोमैटो", "जोमाटो", "चाट", "पराठा", "पराठे", "रोटी", "गोलगप्पे", "पानीपुरी", "पोहा", "सैंडविच",
    )
    private val TRANSPORT = set(
        "auto", "rickshaw", "cab", "taxi", "bus", "metro", "train", "petrol", "diesel", "fare", "travel", "flight", "parking", "toll", "ride",
        "ऑटो", "रिक्शा", "कैब", "टैक्सी", "मेट्रो", "ट्रेन", "पेट्रोल", "डीज़ल", "उबर", "ओला", "रैपिडो", "फ्लाइट", "पार्किंग", "टोल", "भाड़ा",
    )
    private val GROCERIES = set(
        "groceries", "grocery", "ration", "vegetables", "veggies", "vegetable", "sabzi", "sabji", "sabzee", "fruits", "fruit", "milk", "doodh", "eggs",
        "egg", "anda", "ande", "bread", "kirana", "atta", "rice", "chawal", "dal", "daal", "soap", "shampoo", "toothpaste", "detergent", "toiletries",
        "राशन", "सब्ज़ी", "सब्जियां", "फल", "दूध", "अंडे", "अंडा", "ब्रेड", "किराना", "आटा", "चावल", "दाल", "तेल", "साबुन", "शैम्पू", "ग्रोसरी", "ग्रॉसरी",
        "ज़ेप्टो", "जेप्टो", "ब्लिंकिट",
    )
    private val SHOPPING = set(
        "shopping", "clothes", "cloth", "kapde", "kapda", "shirt", "tshirt", "jeans", "shoes", "sneakers", "chappal", "slippers", "dress", "kurta",
        "bag", "earphones", "headphones", "charger", "gift", "gifts", "cosmetics", "makeup", "perfume",
        "शॉपिंग", "कपड़े", "कपड़ा", "शर्ट", "टीशर्ट", "जींस", "जूते", "चप्पल", "ड्रेस", "कुर्ता", "बैग", "घड़ी", "ईयरफोन", "चार्जर", "गिफ्ट", "तोहफा",
        "अमेज़न", "फ्लिपकार्ट", "मिंत्रा",
    )
    private val ENTERTAINMENT = set(
        "movie", "movies", "film", "cinema", "netflix", "prime", "hotstar", "spotify", "game", "games", "gaming", "concert", "party", "outing", "club",
        "bowling", "picnic", "फ़िल्म", "मूवी", "सिनेमा", "पार्टी", "गेम", "नेटफ्लिक्स", "पिकनिक",
    )
    private val EDUCATION = set(
        "book", "books", "notes", "stationery", "pen", "pens", "pencil", "notebook", "notebooks", "copy", "xerox", "photocopy", "printout",
        "printouts", "print", "course", "class", "classes", "tuition", "coaching", "exam", "exams", "fees", "fee", "library", "kitab", "kitaab",
        "kitabein", "kitaabein", "padhai", "project", "assignment",
        "किताब", "किताबें", "किताबे", "कॉपी", "पेन", "फीस", "कोर्स", "क्लास", "ट्यूशन", "कोचिंग", "परीक्षा", "एग्जाम", "ज़ेरॉक्स", "कॉलेज", "पढ़ाई", "प्रिंट", "प्रोजेक्ट",
    )
    private val BILLS = set(
        "rent", "bill", "bills", "electricity", "light", "bijli", "wifi", "internet", "broadband", "recharge", "emi", "gas", "cylinder", "maintenance",
        "subscription", "kiraya", "kiraaya", "hostel", "pg",
        "किराया", "बिल", "बिजली", "वाईफाई", "इंटरनेट", "रिचार्ज", "गैस", "सिलेंडर", "ईएमआई", "हॉस्टल", "पीजी", "रेंट",
    )
    private val FIXED_WORDS = set("rent", "kiraya", "kiraaya", "किराया", "रेंट", "emi", "ईएमआई", "fees", "fee", "फीस", "subscription", "hostel", "हॉस्टल", "pg", "पीजी")
    private val KEYWORDS: Map<String, String> = buildMap {
        listOf("Food" to FOOD, "Transport" to TRANSPORT, "Groceries" to GROCERIES, "Shopping" to SHOPPING, "Entertainment" to ENTERTAINMENT,
            "Education" to EDUCATION, "Bills" to BILLS).forEach { (cat, words) -> words.forEach { putIfAbsent(it, cat) } }
    }
    /** "बस" is a bus, but also "just": used only when nothing else names the category. */
    private val WEAK: Map<String, String> = mapOf(norm("बस") to "Transport")
}
