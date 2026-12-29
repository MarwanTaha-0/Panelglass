package com.smnexstudio.panelglass.core.model

/**
 * How a glossary term is compared with a page, and with another term.
 *
 * Two names are the same name whatever their case, their punctuation or their spacing: `Jin-Woo`, `Jin Woo` and
 * `jin woo` are one character, and a page that writes him as `Jin-Woo,` is still about him. The comparison used to be
 * the raw characters, so a page that wrote a name in capitals carried none of the glossary that named it, and a series
 * could hold the same character twice under two spellings - two rows, two renderings, and whichever the page matched.
 *
 * Each script writes its words its own way, and the comparison follows it:
 * - **Japanese** writes no spaces and glues its particles onto a name (`ミナと先輩`), so a term of Chinese characters or
 *   kana is looked for inside the text.
 * - **Korean** writes spaces between its words but glues the particle onto the name (`진우는`), so a term is a whole
 *   token, or a token that is the term with one of those particles after it - a whole particle, ending the token.
 * - **Arabic** glues its prepositions and its possessives on (`وجينو`, `الجينو`, `جينوه`), so a term is a token, a token
 *   with one of those prefixes before it, or one with one of those suffixes after it.
 * - **Every other script** matches as a whole token.
 */
object GlossaryMatch {
    /** Everything that is not a letter or a digit separates words: `Jin-Woo` and `Jin Woo` are the same two words. */
    private val SEPARATORS = Regex("[^\\p{L}\\p{N}]+")

    /** The form two terms are compared in: lower case, words separated by one space, nothing else. */
    fun key(text: String): String = SEPARATORS.replace(text.lowercase(), " ").trim()

    /**
     * Whether [page] uses the term [source]: anywhere in the text for a term of Chinese characters or kana, and as a
     * whole word - in any case or spacing, with what that script glues onto a word - for every other script.
     */
    fun used(source: String, page: String): Boolean = count(source, page) > 0

    /**
     * How many times [page] says the term [source], by the rule [used] describes.
     *
     * This is the count the automatic glossary is built on. The model's own count used to be believed, and a model that
     * overstates fills a glossary with words the series said twice; the lines are what can be counted.
     */
    fun count(source: String, page: String): Int {
        val term = key(source)
        if (term.isEmpty()) return 0
        val text = key(page)
        if (text.isEmpty()) return 0
        if (term.any { isJapanese(it) }) return occurrences(text, term)
        val korean = term.any { isHangul(it) }
        val arabic = term.any { isArabic(it) }
        var total = 0
        var at = text.indexOf(term)
        while (at >= 0) {
            val end = at + term.length
            if (startsAt(text, at, arabic) && endsAt(text, end, korean, arabic)) total++
            at = text.indexOf(term, at + 1)
        }
        return total
    }

    /**
     * Whether [text] is the term itself, or the term with one of the particles it is written with glued on: `진우는` and
     * `ミナと` are those terms, while `진우리` is a longer word that only starts the same way.
     *
     * The strict form of [used], for the one place a match is written into a line ([TextCheck.withNamesFrom]): there the
     * term replaces what it matched, so a longer word must not be answered with a name it merely begins with.
     */
    fun startsWithTerm(source: String, text: String): Boolean {
        val term = key(source)
        val whole = key(text)
        if (term.isEmpty() || whole.isEmpty()) return false
        if (whole == term) return true
        if (!whole.startsWith(term)) return false
        val rest = whole.substring(term.length)
        return rest in KOREAN_PARTICLES || rest in KANA_PARTICLES || isParticles(rest)
    }

    /**
     * Whether [rest] is nothing but Korean particles: one, or two or three stacked ([particleEndsAt] reads the same
     * stacking the other way round). 진우에서는 is 진우 with 에서 and 는 on it, and the glossary holds 진우.
     */
    private fun isParticles(rest: String): Boolean {
        if (rest.isEmpty()) return false
        for (particle in KOREAN_PARTICLES) {
            if (!rest.startsWith(particle)) continue
            val next = rest.substring(particle.length)
            if (next.isEmpty() || isParticles(next)) return true
        }
        return false
    }

    /**
     * [text] without the particles Korean glues onto a name, or [text] itself when it carries none.
     *
     * For the one path that has no glossary to ask ([TextCheck.withNamesFrom]): an unknown Korean name arrives with its
     * particle attached, and transliterating the particle as part of the name gives جينوغا for 진우가.
     *
     * The longest particle that fits goes first, because the shortest one would cut a name that happens to end in a
     * particle's syllable: 미나 ends with 나, which is a particle, and cutting it leaves 미 - half a name, in the one
     * place there is no glossary to put it back. So a name is only cut when what is left is still a name (two syllables
     * at least), and the cut is repeated for a second particle stacked on the first (진우에서는).
     */
    fun withoutParticle(text: String): String {
        var name = text
        var cuts = 0
        while (cuts < MAX_PARTICLES_ON_A_NAME) {
            val particle = KOREAN_PARTICLES.sortedByDescending { it.length }
                .firstOrNull { name.length > it.length && name.endsWith(it) } ?: break
            val stem = name.dropLast(particle.length)
            if (stem.count { isHangul(it) } < MIN_NAME_SYLLABLES) break
            name = stem
            cuts++
        }
        return name
    }

    /** How many particles Korean may stack on one name before what is left is not a name any more: 진우 + 에서 + 는. */
    private const val MAX_PARTICLES_ON_A_NAME = 2

    /** Shortest stem a name is cut down to: 미 is not a name, and a cut that leaves it cut a name in half. */
    private const val MIN_NAME_SYLLABLES = 2

    /** Whether a match at [at] starts a word: the text starts there, or one of Arabic's prefixes is in front of it. */
    private fun startsAt(text: String, at: Int, arabic: Boolean): Boolean {
        if (at == 0 || text[at - 1] == ' ') return true
        if (!arabic) return false
        // The token the match sits in, up to the match: `وجينو` starts the word و + جينو, and nothing else does.
        val start = text.lastIndexOf(' ', at - 1) + 1
        return text.substring(start, at) in ARABIC_PREFIXES
    }

    /** Whether a match ending at [end] ends a word, with what its script may glue on after it. */
    private fun endsAt(text: String, end: Int, korean: Boolean, arabic: Boolean): Boolean {
        if (end >= text.length || text[end] == ' ') return true
        if (korean && particleEndsAt(text, end)) return true
        // Arabic's possessive or plural ending is the rest of the token and nothing else: جينو + ه.
        if (arabic) return text.substring(end).substringBefore(' ') in ARABIC_SUFFIXES
        return false
    }

    /**
     * Whether one of Korean's particles starts at [from] and the token ends right after it - or after a second one
     * stacked on it, which Korean does too: 진우 + 에서 + 는.
     */
    private fun particleEndsAt(text: String, from: Int): Boolean {
        for (particle in KOREAN_PARTICLES) {
            if (!text.startsWith(particle, from)) continue
            val next = from + particle.length
            if (next >= text.length || text[next] == ' ') return true
            if (particleEndsAt(text, next)) return true
        }
        return false
    }

    /** Non-overlapping occurrences of [term] in [text], which is already normalised. */
    private fun occurrences(text: String, term: String): Int {
        var total = 0
        var at = text.indexOf(term)
        while (at >= 0) {
            total++
            at = text.indexOf(term, at + term.length)
        }
        return total
    }

    /**
     * The particles Korean writes onto a name with no space: the topic and subject markers, the object marker, the case
     * particles, the honorific 님, and the handful that follow a person's name in ordinary prose.
     */
    private val KOREAN_PARTICLES = setOf(
        "은", "는", "이", "가", "을", "를", "에", "의", "도", "만", "과", "와", "로", "으로", "로서", "으로서",
        "로써", "으로써", "에서", "에게", "에게서", "한테", "께", "께서", "부터", "까지", "처럼", "보다", "마다",
        "조차", "마저", "밖에", "이나", "나", "이랑", "랑", "하고", "야", "아", "여", "이여", "님", "씨",
        // The rest of what a Korean sentence glues onto a name: the plural, the copula and the quoted forms, which are
        // the ones that turn a name into a word the glossary does not match (진우라고, 진우이며, 진우들이).
        "들", "이며", "며", "이고", "고", "이지만", "지만", "라고", "이라고", "라는", "이라는", "이란", "란", "인",
        "이다", "다", "이냐", "냐", "이죠", "죠", "이네", "네", "이야", "이에요", "예요", "이었다", "였다",
        "만큼", "뿐", "대로", "씩", "요", "서", "에서도", "에게도", "한테서", "하고서", "이야말로", "야말로",
    )

    /** The particles Japanese glues onto a name: ミナは, ミナと, ミナの. */
    private val KANA_PARTICLES = setOf(
        "は", "が", "を", "に", "で", "と", "も", "の", "へ", "や", "か", "ね", "よ", "な", "だ", "わ", "ぞ", "ぜ",
        "さ", "から", "まで", "より", "だけ", "しか", "など", "って", "ばかり",
    )

    /** Arabic's prepositions and its article, written onto the word they belong to: وجينو, الجينو, بجينو, لجينو. */
    private val ARABIC_PREFIXES = setOf("و", "ال", "ب", "ل", "لل", "ف", "وب", "وال", "بال", "كال", "ولل")

    /**
     * Arabic's possessives and its plural endings, written onto the name: جينوه, جينوها, جينوهم, كتابك, أعطني.
     *
     * ك is the one every name takes when it is addressed ("your"), and ني is the same "my" after the letters that do not
     * take ي: both were missing, so a name the reader is addressed by did not match the term the glossary holds.
     */
    private val ARABIC_SUFFIXES = setOf(
        "ه", "ها", "هم", "هما", "هن", "كم", "كن", "ك", "نا", "ني", "ي", "كما", "ة", "ات", "ين", "ون", "ان",
    )

    /** Whether [c] is a Chinese character, a hiragana or a katakana: the scripts written without spaces. */
    fun isJapanese(c: Char): Boolean =
        c in '\u4E00'..'\u9FFF' || c in '\u3400'..'\u4DBF' || isKana(c)

    /** Whether [c] is a hiragana or a katakana. */
    fun isKana(c: Char): Boolean = c in '\u3040'..'\u309F' || c in '\u30A0'..'\u30FF'

    /** Whether [c] is a Hangul letter: the script a particle is glued onto a name with. */
    fun isHangul(c: Char): Boolean =
        c in '\uAC00'..'\uD7A3' || c in '\u1100'..'\u11FF' || c in '\u3130'..'\u318F'

    /** Whether [c] is an Arabic letter, the script whose prepositions and possessives are written onto the word. */
    fun isArabic(c: Char): Boolean =
        c in '\u0600'..'\u06FF' || c in '\u0750'..'\u077F' || c in '\u08A0'..'\u08FF' ||
            c in '\uFB50'..'\uFDFF' || c in '\uFE70'..'\uFEFF'
}
