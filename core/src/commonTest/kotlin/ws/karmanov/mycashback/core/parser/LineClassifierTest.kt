package ws.karmanov.mycashback.core.parser

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class LineClassifierTest {

    private val imageWidth = 1000
    private val imageHeight = 2000

    private fun line(
        text: String,
        box: Box = Box(0.1, 0.1, 0.9, 0.12),
        confidence: Double = 0.9,
        brightness: Double? = 0.5,
    ) = OcrLine(text, box, confidence, brightness)

    private fun page(vararg lines: OcrLine) = OcrPage(imageWidth, imageHeight, lines.toList())

    /** All segments of one line, noise included. */
    private fun segments(text: String, box: Box = Box(0.1, 0.1, 0.9, 0.12)): List<Segment> {
        val sanitized = sanitize(page(line(text, box)))
        assertEquals(1, sanitized.size, "\"$text\" survives sanitisation")
        return LineClassifier.segmentsOf(sanitized.single())
    }

    private fun kind(text: String): SegmentKind = segments(text).single().kind

    private fun entry(text: String): SegmentKind.Entry = assertIs<SegmentKind.Entry>(kind(text), text)

    private fun assertNoise(text: String) {
        assertIs<SegmentKind.Noise>(kind(text), "\"$text\" is noise")
    }

    // --- percentages and display names -------------------------------------------------------

    @Test
    fun selfContainedLineYieldsEntryWithPercentAndUpTo() {
        val plain = entry("5% Такси")
        assertEquals("Такси", plain.name)
        assertEquals("5", plain.percent.value)
        assertFalse(plain.upTo)

        val upTo = entry("до 7 % Аптеки")
        assertEquals("Аптеки", upTo.name)
        assertEquals("7", upTo.percent.value)
        assertTrue(upTo.upTo)

        val fractional = entry("Кафе и рестораны 1,5%")
        assertEquals("Кафе и рестораны", fractional.name)
        assertEquals("1.5", fractional.percent.value)
    }

    @Test
    fun barePercentageHasNoName() {
        val bare = assertIs<SegmentKind.BarePercent>(kind("5%"))
        assertEquals("5", bare.percent.value)
        assertFalse(bare.upTo)
        val upTo = assertIs<SegmentKind.BarePercent>(kind("до 10 %"))
        assertTrue(upTo.upTo)
        // A single stray letter (an icon fragment) does not make a name.
        assertIs<SegmentKind.BarePercent>(kind("> 3%"))
        assertIs<SegmentKind.BarePercent>(kind("Ж 3%"))
    }

    @Test
    fun displayNameKeepsInnerPunctuation() {
        assertEquals("Связь, Интернет и ТВ", entry("Связь, Интернет и ТВ 5%").name)
    }

    @Test
    fun displayNameDropsSeparatorsAdjacentToThePercentage() {
        assertEquals("Такси", entry("Такси — 5%").name)
        assertEquals("Аптеки", entry("5% – Аптеки").name)
        assertEquals("Кафе", entry("Кафе: 5%").name)
        assertEquals("Отели", entry("5% • Отели").name)
        assertEquals("Отели", entry("5% · Отели").name)
        assertEquals("Такси", entry("Такси - 5%").name)
    }

    @Test
    fun displayNameIsTrimmedAndWhitespaceCollapsed() {
        assertEquals("Кафе и рестораны", entry("   5%    Кафе   и\t рестораны  ").name)
        assertEquals("Кафе рестораны", entry("Кафе 5% рестораны").name)
    }

    @Test
    fun entryKeyIsTheCategoryKeyOfTheName() {
        val entry = entry("5% КАфе и РеСТОраНы=")
        assertEquals("КАфе и РеСТОраНы=", entry.name)
        assertEquals("кафе и рестораны", entry.key)
    }

    @Test
    fun shortNamesInSelfContainedLinesAreEntries() {
        val tv = entry("5% ТВ")
        assertEquals("ТВ", tv.name)
        assertEquals("5", tv.percent.value)
        val rail = entry("ЖД 3%")
        assertEquals("ЖД", rail.name)
        assertEquals("3", rail.percent.value)
    }

    // --- multiple percentages in one line -----------------------------------------------------

    @Test
    fun namesFollowingPercentagesSplitIntoOneSegmentPerPercentage() {
        val parts = segments("5% Такси 5% Кафе и рестораны")
        val entries = parts.map { assertIs<SegmentKind.Entry>(it.kind) }
        assertEquals(listOf("Такси", "Кафе и рестораны"), entries.map { it.name })
        assertEquals(listOf("5", "5"), entries.map { it.percent.value })
    }

    @Test
    fun namesPrecedingPercentagesSplitIntoOneSegmentPerPercentage() {
        val parts = segments("Такси 5% Кафе и рестораны 3%")
        val entries = parts.map { assertIs<SegmentKind.Entry>(it.kind) }
        assertEquals(listOf("Такси", "Кафе и рестораны"), entries.map { it.name })
        assertEquals(listOf("5", "3"), entries.map { it.percent.value })
    }

    @Test
    fun namesPrecedingPercentagesEndAtTheLastPercentage() {
        val parts = segments("Такси 5% Кафе 3% Условия начисления")
        val entries = parts.map { assertIs<SegmentKind.Entry>(it.kind) }
        assertEquals(listOf("Такси" to "5", "Кафе" to "3"), entries.map { it.name to it.percent.value })
        assertEquals("Кафе 3%", parts.last().text)
    }

    @Test
    fun aStrayLetterBeforeTheFirstPercentageKeepsNamesFollowing() {
        // One letter (an icon fragment) is not a name, so names still follow their percentages.
        for (text in listOf("Ж 5% Такси 3% Отели", "> 5% Такси 3% Отели")) {
            val entries = segments(text).map { assertIs<SegmentKind.Entry>(it.kind, text) }
            assertEquals(listOf("Такси" to "5", "Отели" to "3"), entries.map { it.name to it.percent.value }, text)
        }
    }

    @Test
    fun twoLettersBeforeTheFirstPercentageMakeNamesPrecede() {
        val entries = segments("ЖД 5% Такси 3%").map { assertIs<SegmentKind.Entry>(it.kind) }
        assertEquals(listOf("ЖД" to "5", "Такси" to "3"), entries.map { it.name to it.percent.value })
    }

    @Test
    fun splitNamesNeverContainAPercentage() {
        val texts = listOf(
            "5% Такси 5% Кафе и рестораны",
            "Такси 5% Кафе и рестораны 3%",
            "до 5% Такси до 3,5 % Аптеки 1% Отели",
            "Такси 5 % Аптеки до 2%",
            "Аб 5 5%% Вг",
        )
        val digitThenPercent = Regex("[0-9]\\s*%")
        for (text in texts) {
            for (segment in segments(text)) {
                val name = (segment.kind as? SegmentKind.Entry)?.name ?: continue
                assertFalse(digitThenPercent.containsMatchIn(name), "\"$name\" from \"$text\"")
            }
        }
    }

    @Test
    fun splitSegmentBoxesAreOrderedSlicesOfTheLineBox() {
        val box = Box(0.1, 0.2, 0.9, 0.22)
        val parts = segments("5% Такси 5% Кафе и рестораны", box)
        assertEquals(2, parts.size)
        val lineLeft = box.left * imageWidth
        val lineRight = box.right * imageWidth
        for (part in parts) {
            assertTrue(part.rect.left >= lineLeft - 1e-9 && part.rect.right <= lineRight + 1e-9, "${part.rect}")
            assertTrue(part.rect.left < part.rect.right)
            assertEquals(box.top * imageHeight, part.rect.top, 1e-9)
            assertEquals(box.bottom * imageHeight, part.rect.bottom, 1e-9)
        }
        assertTrue(parts[0].rect.right <= parts[1].rect.left + 1e-9, "first slice ends before the second starts")
    }

    @Test
    fun splitSegmentsInheritBrightnessAndConfidence() {
        val sanitized = sanitize(page(line("5% Такси 3% Отели", confidence = 0.7, brightness = 0.33))).single()
        val parts = LineClassifier.segmentsOf(sanitized)
        assertEquals(2, parts.size)
        assertTrue(parts.all { it.confidence == 0.7 && it.brightness == 0.33 })
    }

    // --- generic words, limits and conditions -------------------------------------------------

    private fun bare(text: String): SegmentKind.BarePercent = assertIs<SegmentKind.BarePercent>(kind(text), text)

    private fun candidate(text: String): SegmentKind.NameCandidate = assertIs<SegmentKind.NameCandidate>(kind(text), text)

    @Test
    fun genericWordsListIsTheTicketList() {
        assertEquals(
            setOf(
                "кэшбэк", "кешбэк", "кэшбек", "кешбек", "кэшбэка", "кешбэка", "cashback", "возврат",
                "вернем", "бонусы", "бонусами", "баллы", "баллами", "рублями", "на",
            ),
            GENERIC_WORDS,
        )
        for (word in GENERIC_WORDS) assertEquals(word, categoryKey(word), "$word is a comparison key")
    }

    @Test
    fun percentageWithOnlyGenericWordsIsBare() {
        for (text in listOf("Кэшбэк 5%", "Кешбэк 5%", "Cashback 5%", "Возврат 5%", "Бонусами на 5%", "5% кэшбэка", "Вернём 5%", "БАЛЛАМИ 5%")) {
            assertEquals("5", bare(text).percent.value, text)
        }
        assertTrue(bare("Кэшбэк до 5%").upTo)
    }

    @Test
    fun genericWordNextToARealNameKeepsTheEntry() {
        val entry = entry("Кэшбэк на такси 5%")
        assertEquals("Кэшбэк на такси", entry.name)
        assertEquals("кэшбэк на такси", entry.key)
    }

    @Test
    fun genericWordsAreNeverMatchedFuzzily() {
        assertEquals("Кэшбак", entry("Кэшбак 5%").name)
        assertEquals("Кэшбэкк", entry("Кэшбэкк 5%").name)
    }

    /** Every supported limit form, in its canonical spelling. */
    private val limitForms = listOf(
        "до 3000 ₽",
        "до 1 000 ₽ в месяц",
        "макс. 3000 руб",
        "не более 5 000 р. в мес.",
        "максимум 500 руб.",
        "до 3000 ₽/мес",
    )

    @Test
    fun limitIsRemovedAsANameSuffix() {
        for (limit in limitForms) {
            assertEquals("Такси", entry("Такси 5% $limit").name, limit)
            assertEquals("Такси", entry("5% Такси $limit").name, limit)
            assertEquals("Такси", candidate("Такси $limit").name, limit)
            assertEquals("такси", candidate("Такси $limit").key, limit)
        }
    }

    @Test
    fun limitIsRemovedFromTheMiddleOfAName() {
        for (limit in limitForms) {
            assertEquals("Такси и каршеринг", entry("Такси $limit и каршеринг 5%").name, limit)
            assertEquals("Такси и каршеринг", candidate("Такси $limit и каршеринг").name, limit)
        }
    }

    @Test
    fun standaloneLimitIsNoise() {
        for (limit in limitForms) {
            assertNoise(limit)
            assertNoise(limit.uppercase())
        }
    }

    @Test
    fun percentageWithOnlyALimitIsBare() {
        for (limit in limitForms) {
            val bare = bare("5% $limit")
            assertEquals("5", bare.percent.value, limit)
            assertFalse(bare.upTo, limit)
        }
    }

    @Test
    fun limitMatcherFindsEveryFormAndNothingElse() {
        for (limit in limitForms) assertEquals("", removeMonetaryLimits(limit), limit)
        assertEquals("Такси", removeMonetaryLimits("Такси ДО 3 000 РУБ. В МЕСЯЦ"))
        // The keyword must be a whole word.
        assertEquals("Подо 3000 ₽", removeMonetaryLimits("Подо 3000 ₽"))
        // "руб" followed by a letter is not a currency marker.
        assertEquals("до 100 рублей", removeMonetaryLimits("до 100 рублей"))
        // Grouping uses single groups of three digits.
        assertEquals("до 1 0000 ₽", removeMonetaryLimits("до 1 0000 ₽"))
    }

    @Test
    fun textThatOnlyLooksLikeALimitStaysInTheName() {
        assertEquals("Товары до дома", entry("Товары до дома 5%").name)
        val upTo = entry("Такси до 5%")
        assertEquals("Такси", upTo.name)
        assertTrue(upTo.upTo)
        assertEquals("Такси до 3000", entry("Такси до 3000 5%").name)
        assertEquals("Такси до 3000", candidate("Такси до 3000").name)
        assertEquals("Такси 100 рублей", entry("Такси 100 рублей 5%").name)
        assertEquals("Подарки 100 рублей", candidate("Подарки 100 рублей").name)
    }

    @Test
    fun conditionSuffixIsRemovedFromNames() {
        assertEquals("Такси", entry("Такси 5% только по кредитной карте").name)
        assertEquals("Все покупки", entry("Все покупки кроме АЗС 1%").name)
        assertEquals("все покупки", entry("Все покупки кроме АЗС 1%").key)
        assertEquals("Все покупки", candidate("Все покупки, кроме АЗС").name)
        assertEquals("Такси", candidate("Такси ТОЛЬКО ПО карте").name)
    }

    @Test
    fun conditionWordsMustBeWholeWords() {
        assertEquals("Кромешная тьма", entry("Кромешная тьма 5%").name)
        assertEquals("Только покупки", entry("Только покупки 5%").name)
        assertEquals("Покроме", candidate("Покроме").name)
    }

    @Test
    fun strippingRepeatsTheLetterCountAndGenericChecks() {
        assertEquals("5", bare("5% до 3000 ₽").percent.value)
        assertEquals("5", bare("5% только по кредитной карте").percent.value)
        assertEquals("5", bare("Кэшбэк 5% до 3000 ₽").percent.value)
        assertEquals("5", bare("Кэшбэк 5% кроме АЗС").percent.value)
        // A candidate left with one letter is noise; with a two-letter alias it is a candidate.
        assertNoise("Ж кроме АЗС")
        assertEquals("ЖД", candidate("ЖД до 3000 ₽").name)
        assertNoise("ЖК до 3000 ₽")
    }

    // --- line-break hyphens and the name box ----------------------------------------------------

    @Test
    fun lineBreakHyphenAfterALetterIsFlagged() {
        val candidate = candidate("Развле-")
        assertTrue(candidate.endsWithHyphen)
        assertEquals("Развле", candidate.name)

        val percentFirst = entry("5% Развле-")
        assertTrue(percentFirst.endsWithHyphen)
        assertEquals("Развле", percentFirst.name)

        val percentAfter = entry("Развле- 5%")
        assertTrue(percentAfter.endsWithHyphen)
        assertEquals("Развле", percentAfter.name)

        assertTrue(candidate("Развле\u2010").endsWithHyphen, "a Unicode hyphen")
        assertTrue(entry("Развле- 5% до 3000 ₽").endsWithHyphen, "a limit after the percentage is not the name part")
    }

    @Test
    fun hyphenAfterASpaceOrNoHyphenIsNotFlagged() {
        val spaced = candidate("Кафе -")
        assertFalse(spaced.endsWithHyphen)
        assertEquals("Кафе", spaced.name)
        assertFalse(candidate("Развле").endsWithHyphen)
        val entry = entry("Развле 5%")
        assertFalse(entry.endsWithHyphen)
        assertEquals("Развле", entry.name)
        assertFalse(entry("Развле- 5% Кино").endsWithHyphen, "the name part ends on the far side of the percentage")
        assertFalse(entry("Такси 5% —").endsWithHyphen, "a dash after the percentage holds no letter")
    }

    @Test
    fun lineBreakHyphenHelperLooksAtTheEndOfTheNamePart() {
        assertTrue(endsWithLineBreakHyphen("Развле-  "))
        assertTrue(endsWithLineBreakHyphen("Развле- только по карте"))
        assertFalse(endsWithLineBreakHyphen("-"))
        assertFalse(endsWithLineBreakHyphen("5-"))
        assertFalse(endsWithLineBreakHyphen("Кафе —"))
        assertFalse(endsWithLineBreakHyphen(""))
    }

    /** Asserts the horizontal extent of [text]'s name rect, and that it keeps the segment's vertical extent. */
    private fun assertNameRect(text: String, left: Double, right: Double, message: String = text) {
        val segment = segments(text).single()
        val nameRect = assertIs<SegmentKind.Entry>(segment.kind, text).nameRect
        assertEquals(left, nameRect.left, 1e-9, message)
        assertEquals(right, nameRect.right, 1e-9, message)
        assertEquals(segment.rect.top, nameRect.top, message)
        assertEquals(segment.rect.bottom, nameRect.bottom, message)
    }

    @Test
    fun entryNameRectIsTheSliceHoldingTheName() {
        // The default line box spans 100..900 px horizontally: 800 px over the text's characters.
        assertNameRect("5% Развле-", 100.0 + 800.0 * 3 / 10, 100.0 + 800.0 * 9 / 10)
        assertNameRect("Развле- 5%", 100.0, 100.0 + 800.0 * 6 / 10)
        assertNameRect("Такси 5% только по карте", 100.0, 100.0 + 800.0 * 5 / 24, "a condition is not the name part")
        assertNameRect("Кафе 5% бар", 100.0, 900.0, "a name on both sides spans the segment")
    }

    @Test
    fun splitSegmentNameRectLiesInsideItsSegment() {
        for (segment in segments("5% Такси 3% Кафе и рестораны")) {
            val entry = assertIs<SegmentKind.Entry>(segment.kind)
            assertTrue(entry.nameRect.left > segment.rect.left && entry.nameRect.right <= segment.rect.right, segment.text)
            assertEquals(segment.rect.top, entry.nameRect.top)
            assertEquals(segment.rect.bottom, entry.nameRect.bottom)
        }
    }

    // --- standalone names and noise -----------------------------------------------------------

    @Test
    fun standaloneShortNameIsNoise() {
        assertNoise("ЖК")
    }

    @Test
    fun fragmentsOfOneOrTwoCharactersAreNoise() {
        for (text in listOf("a", "Ж", "ok", "Ок", "ЖК", ">", "•", "12", "@@")) assertNoise(text)
    }

    @Test
    fun shortLowerCaseCyrillicTextIsAWordTail() {
        for (text in listOf("ки", "ты", "я", "ки-")) {
            val tail = assertIs<SegmentKind.WordTail>(kind(text), text)
            assertEquals(text.trimEnd('-'), tail.name)
        }
        for (text in listOf("Ки", "ok", "к1", "ЖК")) assertNoise(text)
    }

    @Test
    fun twoLetterDictionaryAliasesAreNameCandidates() {
        for (text in listOf("ЖД", "ТВ", "Ж/Д")) {
            val candidate = assertIs<SegmentKind.NameCandidate>(kind(text), text)
            assertEquals(text, candidate.name)
            assertEquals(categoryKey(text), candidate.key)
        }
        for (text in listOf("ЖК", "Ок")) assertNoise(text)
    }

    @Test
    fun badgesAndLogosAreNoise() {
        for (text in listOf("premim", "premium", "PREMIUM", "prernium", "Premium", "premiÚm", "prémium", "tutu", "TUTU")) assertNoise(text)
    }

    @Test
    fun headingsButtonsAndCaptionsAreNoise() {
        for (text in listOf(
            "Ваши категории в декабре",
            "Ваши категории",
            "Условия начисления",
            "Только по кредитной карте",
            "Только по кредитной карте=",
            "Подробнее",
            "Кроме покупок за рубежом",
        )) assertNoise(text)
    }

    @Test
    fun categoryNamesAreNotNoise() {
        // "Кромешная тьма" starts with the letters of the phrase "кроме" but not with the whole word.
        for (text in listOf("Такси", "Отели", "Кафе и рестораны", "Все покупки", "Связь, Интернет и ТВ", "Lamoda", "Кромешная тьма")) {
            val candidate = assertIs<SegmentKind.NameCandidate>(kind(text), text)
            assertEquals(text, candidate.name)
            assertEquals(categoryKey(text), candidate.key)
        }
    }

    @Test
    fun nameCandidateDropsEdgeSeparators() {
        assertEquals("Такси", assertIs<SegmentKind.NameCandidate>(kind("— Такси :")).name)
    }

    @Test
    fun classifyDropsNoiseAndKeepsOtherSegments() {
        val result = LineClassifier.classify(
            page(
                line("Ваши категории в декабре"),
                line("Такси"),
                line("5%"),
                line("premium"),
                line("3% Отели"),
                line("ЖК"),
            ),
        )
        assertEquals(
            listOf(SegmentKind.NameCandidate::class, SegmentKind.BarePercent::class, SegmentKind.Entry::class),
            result.map { it.kind::class },
        )
    }

    // --- sanitisation -------------------------------------------------------------------------

    @Test
    fun sanitiseConvertsToPixelSpaceAndNormalisesText() {
        val result = sanitize(page(line("  5%   Такси ", Box(0.1, 0.25, 0.5, 0.3)))).single()
        assertEquals("5% Такси", result.text)
        assertEquals(Rect(100.0, 500.0, 500.0, 600.0), result.rect)
    }

    @Test
    fun sanitiseDropsBlankTextAndNonFiniteValues() {
        val nan = Double.NaN
        val inf = Double.POSITIVE_INFINITY
        val result = sanitize(
            page(
                line(""),
                line("   \t "),
                line("Такси", Box(nan, 0.1, 0.5, 0.2)),
                line("Такси", Box(0.1, 0.1, inf, 0.2)),
                line("Такси", Box(0.1, Double.NEGATIVE_INFINITY, 0.5, 0.2)),
                line("Такси", confidence = nan),
                line("Такси", confidence = inf),
                line("Отели"),
            ),
        )
        assertEquals(listOf("Отели"), result.map { it.text })
    }

    @Test
    fun sanitiseDropsNegativeAndDegenerateBoxes() {
        val result = sanitize(
            page(
                line("inverted x", Box(0.5, 0.1, 0.4, 0.2)),
                line("inverted y", Box(0.1, 0.3, 0.5, 0.2)),
                line("zero width", Box(0.3, 0.1, 0.3, 0.2)),
                line("zero height", Box(0.1, 0.2, 0.5, 0.2)),
                line("fully outside", Box(1.2, 0.1, 1.5, 0.2)),
                line("kept"),
            ),
        )
        assertEquals(listOf("kept"), result.map { it.text })
    }

    @Test
    fun sanitiseClampsOutOfRangeValues() {
        val result = sanitize(page(line("Такси", Box(-0.1, -0.5, 1.3, 0.2), confidence = 1.7, brightness = -0.2))).single()
        assertEquals(Rect(0.0, 0.0, imageWidth.toDouble(), 0.2 * imageHeight), result.rect)
        assertEquals(1.0, result.confidence)
        assertEquals(0.0, result.brightness)

        val bright = sanitize(page(line("Такси", confidence = -3.0, brightness = 4.0))).single()
        assertEquals(0.0, bright.confidence)
        assertEquals(1.0, bright.brightness)
    }

    @Test
    fun sanitiseTreatsNonFiniteBrightnessAsAbsent() {
        val result = sanitize(page(line("Такси", brightness = Double.NaN), line("Отели", brightness = null)))
        assertEquals(listOf("Такси", "Отели"), result.map { it.text })
        assertTrue(result.all { it.brightness == null })
    }

    @Test
    fun zeroOrNegativeImageSizeYieldsNothing() {
        val lines = listOf(line("5% Такси"))
        assertEquals(emptyList(), LineClassifier.classify(OcrPage(0, 100, lines)))
        assertEquals(emptyList(), LineClassifier.classify(OcrPage(100, 0, lines)))
        assertEquals(emptyList(), LineClassifier.classify(OcrPage(-5, -5, lines)))
        assertEquals(emptyList(), LineClassifier.classify(OcrPage(100, 100, emptyList())))
    }

    @Test
    fun randomAndDegenerateInputNeverThrows() {
        val random = Random(20261211)
        val alphabet = "0123456789%%%.,  -–—:•·=ДдОоТакксиВсёеЁPREMIUMpremiumtutu \t\n"
        val specials = doubleArrayOf(
            Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, -1.0, 0.0, 0.5, 1.0, 2.0,
            Double.MAX_VALUE, -Double.MAX_VALUE, Double.MIN_VALUE,
        )

        fun number(): Double = if (random.nextInt(4) == 0) specials[random.nextInt(specials.size)] else random.nextDouble(-0.2, 1.2)

        fun text(): String = buildString {
            repeat(random.nextInt(0, 40)) { append(alphabet[random.nextInt(alphabet.length)]) }
        }

        repeat(500) {
            val lines = List(random.nextInt(0, 20)) {
                OcrLine(
                    text = text(),
                    box = Box(number(), number(), number(), number()),
                    confidence = number(),
                    brightness = if (random.nextBoolean()) null else number(),
                )
            }
            val width = listOf(0, -1, 1, 1179, Int.MAX_VALUE)[random.nextInt(5)]
            val height = listOf(0, -1, 1, 2556, Int.MAX_VALUE)[random.nextInt(5)]
            val segments = LineClassifier.classify(OcrPage(width, height, lines))
            for (segment in segments) {
                val rect = segment.rect
                assertTrue(rect.left.isFinite() && rect.top.isFinite() && rect.right.isFinite() && rect.bottom.isFinite())
                assertTrue(rect.left < rect.right && rect.top < rect.bottom, "$rect")
                assertTrue(rect.left >= 0.0 && rect.right <= width.toDouble() && rect.top >= 0.0 && rect.bottom <= height.toDouble())
                assertTrue(segment.confidence in 0.0..1.0)
                segment.brightness?.let { assertTrue(it in 0.0..1.0) }
                assertFalse(segment.kind is SegmentKind.Noise)
                val name = when (val kind = segment.kind) {
                    is SegmentKind.Entry -> kind.name
                    is SegmentKind.NameCandidate -> kind.name
                    else -> null
                }
                if (name != null) {
                    assertTrue(PercentMatcher.findAll(name).isEmpty(), "\"$name\" holds no percentage")
                    assertTrue(name.isNotBlank())
                }
            }
            for (line in lines) {
                PercentMatcher.findAll(line.text)
                categoryKey(line.text)
            }
        }
    }

    @Test
    fun levenshteinDistance() {
        assertEquals(0, editDistance("premium", "premium"))
        assertEquals(1, editDistance("premim", "premium"))
        assertEquals(2, editDistance("prernium", "premium"))
        assertEquals(7, editDistance("", "premium"))
    }
}
