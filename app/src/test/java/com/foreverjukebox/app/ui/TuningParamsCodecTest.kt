package com.foreverjukebox.app.ui

import com.foreverjukebox.app.engine.AnchorParam
import com.foreverjukebox.app.engine.CustomAnchor
import com.foreverjukebox.app.engine.DEFAULT_MIN_LONG_BRANCH_PERCENT
import com.foreverjukebox.app.engine.MAX_THRESHOLD
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TuningParamsCodecTest {

    @Test
    fun parseExtractsKnownFields() {
        val parsed = TuningParamsCodec.parse("jb=1&lg=0&sq=0&thresh=27&bp=12,34,56&d=3,8&ab=22")

        assertNotNull(parsed)
        assertEquals(27, parsed?.threshold)
        assertEquals(12, parsed?.minProbPercent)
        assertEquals(34, parsed?.maxProbPercent)
        assertEquals(56, parsed?.rampPercent)
        assertTrue(parsed?.justBackwards == true)
        assertEquals(0, parsed?.minJumpDistancePercent)
        assertTrue(parsed?.removeSequentialBranches == true)
        assertEquals(listOf(3, 8), parsed?.deletedEdgeIds)
        assertEquals(AnchorParam.EdgeId(22), parsed?.anchor)
    }

    @Test
    fun parseReadsACustomAnchorPairAndRejectsAMalformedAb() {
        assertEquals(
            AnchorParam.Custom(CustomAnchor(289, 23)),
            TuningParamsCodec.parse("ab=289-23")?.anchor
        )
        assertNull(TuningParamsCodec.parse("ab=23-289")?.anchor)
        assertNull(TuningParamsCodec.parse("ab=12abc")?.anchor)
    }

    @Test
    fun savedTuningKeepsACustomAnchorPair() {
        val raw = TuningParamsCodec.buildSavedTuningParams(
            TuningState(anchor = AnchorParam.Custom(CustomAnchor(289, 23)))
        )
        assertEquals("ab=289-23", raw)
        assertEquals(AnchorParam.Custom(CustomAnchor(289, 23)), TuningParamsCodec.parse(raw)?.anchor)
    }

    @Test
    fun castPayloadKeepsBothAbFormsAndDropsAMalformedOne() {
        assertEquals("ab=12", TuningParamsCodec.buildCastLoadPayload("ab=12"))
        assertEquals(
            "jb=1&ab=289-23",
            TuningParamsCodec.buildCastLoadPayload("jb=1&ab=289-23")
        )
        assertEquals("jb=1", TuningParamsCodec.buildCastLoadPayload("jb=1&ab=23-289"))
    }

    @Test
    fun parseReturnsNullWhenNoKnownFields() {
        val parsed = TuningParamsCodec.parse("foo=1&bar=2")
        assertNull(parsed)
    }

    @Test
    fun parseReadsABelowRangeThresholdAsNoThresholdChosen() {
        val parsed = TuningParamsCodec.parse("thresh=0&jb=1")
        assertNotNull(parsed)
        assertNull(parsed?.threshold)
        assertTrue(parsed?.justBackwards == true)
    }

    @Test
    fun parseClampsAThresholdAboveTheMaximum() {
        assertEquals(MAX_THRESHOLD, TuningParamsCodec.parse("thresh=500")?.threshold)
    }

    @Test
    fun parseRecognizesBooleanAliasesForSequentialRule() {
        val parsedTrue = TuningParamsCodec.parse("sq=true")
        val parsedFalse = TuningParamsCodec.parse("sq=false")

        assertTrue(parsedTrue?.removeSequentialBranches == true)
        assertFalse(parsedFalse?.removeSequentialBranches == true)
    }

    @Test
    fun parseTreatsBooleanFieldsCaseInsensitively() {
        val parsed = TuningParamsCodec.parse("jb=TRUE&lg=False")

        assertTrue(parsed?.justBackwards == true)
        assertEquals(0, parsed?.minJumpDistancePercent)
    }

    @Test
    fun parseIgnoresUnknownParams() {
        assertNull(TuningParamsCodec.parse("foo=bar"))
        assertNull(TuningParamsCodec.parse("am=bogus&foo=bar"))
        assertEquals(TuningParamsCodec.parse("jb=1"), TuningParamsCodec.parse("jb=1&foo=bar"))
    }

    @Test
    fun aStoredAhParamReadsAndBuildsLikeTheStringWithoutIt() {
        val cases = mapOf(
            "ah=1" to null,
            "ah=0" to null,
            "am=bogus&ah=1" to "am=bogus",
            "thresh=45&ah=0" to "thresh=45",
            "jb=1&ah=1&bl=10&bp=1,2,3&d=3,9&ab=289-23&am=lofi&ai=120" to
                "jb=1&bl=10&bp=1,2,3&d=3,9&ab=289-23&am=lofi&ai=120"
        )
        for ((withAh, without) in cases) {
            assertEquals(withAh, TuningParamsCodec.parse(without), TuningParamsCodec.parse(withAh))
            assertEquals(withAh, savedFrom(without), savedFrom(withAh))
            assertEquals(
                withAh,
                TuningParamsCodec.buildCastLoadPayload(without),
                TuningParamsCodec.buildCastLoadPayload(withAh)
            )
            assertTrue(withAh, TuningParamsCodec.savedTuningParamsEquivalent(withAh, without))
        }
        assertNull(TuningParamsCodec.parse("ah=1"))
        assertFalse(TuningParamsCodec.savedTuningParamsEquivalent("jb=1&ah=1", "ah=1"))
    }

    private fun savedFrom(raw: String?): String? {
        val parsed = TuningParamsCodec.parse(raw)
        return TuningParamsCodec.buildSavedTuningParams(
            tuning = TuningParamsCodec.mergeIntoState(TuningState(), parsed),
            audioModeWireValue = parsed?.audioMode?.wireValue,
            audioModeIntensity = parsed?.audioModeIntensity ?: AudioModeIntensity.DEFAULT
        )
    }

    @Test
    fun parseExtractsAudioMode() {
        val parsed = TuningParamsCodec.parse("am=nightcore")

        assertNotNull(parsed)
        assertEquals(JukeboxAudioMode.Nightcore, parsed?.audioMode)
    }

    @Test
    fun parseExtractsLatestAudioModes() {
        assertEquals(JukeboxAudioMode.EightBit, TuningParamsCodec.parse("am=eight_bit")?.audioMode)
        assertEquals(JukeboxAudioMode.Underwater, TuningParamsCodec.parse("am=underwater")?.audioMode)
        assertEquals(JukeboxAudioMode.Cathedral, TuningParamsCodec.parse("am=cathedral")?.audioMode)
        assertEquals(
            JukeboxAudioMode.Cowbell,
            TuningParamsCodec.parse("am=cowbell")?.audioMode
        )
    }

    @Test
    fun audioModesUseExplicitNativeCodes() {
        assertEquals(0, JukeboxAudioMode.Off.nativeModeCode)
        assertEquals(1, JukeboxAudioMode.Nightcore.nativeModeCode)
        assertEquals(2, JukeboxAudioMode.Daycore.nativeModeCode)
        assertEquals(3, JukeboxAudioMode.Vaporwave.nativeModeCode)
        assertEquals(4, JukeboxAudioMode.EightD.nativeModeCode)
        assertEquals(5, JukeboxAudioMode.Lofi.nativeModeCode)
        assertEquals(6, JukeboxAudioMode.EightBit.nativeModeCode)
        assertEquals(7, JukeboxAudioMode.Underwater.nativeModeCode)
        assertEquals(8, JukeboxAudioMode.Cathedral.nativeModeCode)
        assertEquals(9, JukeboxAudioMode.Cowbell.nativeModeCode)
    }

    @Test
    fun parseIgnoresInvalidAudioMode() {
        assertNull(TuningParamsCodec.parse("am=chipmunk"))

        val parsed = TuningParamsCodec.parse("jb=1&am=chipmunk")
        assertNotNull(parsed)
        assertNull(parsed?.audioMode)
        assertTrue(parsed?.justBackwards == true)
    }

    @Test
    fun parseExtractsAudioModeIntensity() {
        val parsed = TuningParamsCodec.parse("am=nightcore&ai=150")

        assertEquals(JukeboxAudioMode.Nightcore, parsed?.audioMode)
        assertEquals(150, parsed?.audioModeIntensity)
    }

    @Test
    fun parseDefaultsAudioModeIntensityWhenAbsent() {
        assertEquals(100, TuningParamsCodec.parse("am=nightcore")?.audioModeIntensity)
    }

    @Test
    fun parseIgnoresIntensityWithoutAudioMode() {
        assertNull(TuningParamsCodec.parse("ai=150"))
        assertEquals(100, TuningParamsCodec.parse("jb=1&ai=150")?.audioModeIntensity)
    }

    @Test
    fun parseIgnoresIntensityForNonIntensityMode() {
        assertEquals(100, TuningParamsCodec.parse("am=lofi&ai=150")?.audioModeIntensity)
        assertEquals(100, TuningParamsCodec.parse("am=off&ai=150&jb=1")?.audioModeIntensity)
    }

    @Test
    fun parseClampsAndSanitizesAudioModeIntensity() {
        assertEquals(50, TuningParamsCodec.parse("am=daycore&ai=49")?.audioModeIntensity)
        assertEquals(150, TuningParamsCodec.parse("am=daycore&ai=151")?.audioModeIntensity)
        assertEquals(100, TuningParamsCodec.parse("am=daycore&ai=abc")?.audioModeIntensity)
        assertEquals(100, TuningParamsCodec.parse("am=daycore&ai=")?.audioModeIntensity)
    }

    @Test
    fun parseClampsBpPercentFields() {
        val parsed = TuningParamsCodec.parse("bp=-5,120,400")

        assertEquals(0, parsed?.minProbPercent)
        assertEquals(100, parsed?.maxProbPercent)
        assertEquals(100, parsed?.rampPercent)
    }

    @Test
    fun parseIgnoresMalformedBpTriplet() {
        val parsed = TuningParamsCodec.parse("bp=10,20")

        assertNotNull(parsed)
        assertNull(parsed?.minProbPercent)
        assertNull(parsed?.maxProbPercent)
        assertNull(parsed?.rampPercent)
    }

    @Test
    fun parseFiltersInvalidDeletedEdgeIds() {
        val parsed = TuningParamsCodec.parse("d=1,-1,foo,3")

        assertEquals(listOf(1, 3), parsed?.deletedEdgeIds)
    }

    @Test
    fun parseDecodesPercentEncodedFields() {
        val parsed = TuningParamsCodec.parse("bp=15%2C45%2C20&d=5%2C8")

        assertEquals(15, parsed?.minProbPercent)
        assertEquals(45, parsed?.maxProbPercent)
        assertEquals(20, parsed?.rampPercent)
        assertEquals(listOf(5, 8), parsed?.deletedEdgeIds)
    }

    @Test
    fun parseAcceptsCanonicalBranchLengths() {
        for (percent in listOf(5, 10, 20, 30)) {
            assertEquals(
                percent,
                TuningParamsCodec.parse("bl=$percent")?.minJumpDistancePercent
            )
        }
    }

    @Test
    fun parseSupportsLegacyLongBranchValues() {
        assertEquals(20, TuningParamsCodec.parse("lg=1")?.minJumpDistancePercent)
        assertEquals(0, TuningParamsCodec.parse("lg=0")?.minJumpDistancePercent)
    }

    @Test
    fun parseAcceptsExplicitZeroBranchLength() {
        assertEquals(0, TuningParamsCodec.parse("bl=0")?.minJumpDistancePercent)
        assertEquals(0, TuningParamsCodec.parse("bl=0&lg=1")?.minJumpDistancePercent)
    }

    @Test
    fun parseCanonicalBranchLengthOverridesLegacyValue() {
        assertEquals(
            5,
            TuningParamsCodec.parse("bl=5&lg=1")?.minJumpDistancePercent
        )
        assertEquals(
            30,
            TuningParamsCodec.parse("bl=30&lg=0")?.minJumpDistancePercent
        )
    }

    @Test
    fun parseInvalidBranchLengthFallsBackToLegacyValue() {
        assertEquals(
            20,
            TuningParamsCodec.parse("bl=15&lg=1")?.minJumpDistancePercent
        )
        assertEquals(
            0,
            TuningParamsCodec.parse("bl=15&lg=0")?.minJumpDistancePercent
        )
        assertNull(TuningParamsCodec.parse("bl=15")?.minJumpDistancePercent)
    }

    @Test
    fun buildCastLoadPayloadIsNullWithoutRawTuning() {
        assertNull(TuningParamsCodec.buildCastLoadPayload(raw = null))
    }

    @Test
    fun buildCastLoadPayloadKeepsSparseRawTuning() {
        val payload = TuningParamsCodec.buildCastLoadPayload(
            raw = "thresh=35&jb=1&bp=1,2,3&d=4,9&ab=22&am=lofi"
        )

        assertEquals("thresh=35&jb=1&bp=1,2,3&d=4,9&ab=22&am=lofi", payload)
    }

    @Test
    fun buildCastLoadPayloadKeepsTheValidBranchProbabilityFields() {
        assertEquals("bp=30,,15", TuningParamsCodec.buildCastLoadPayload(raw = "bp=30,,15"))
        assertEquals("bp=,100,", TuningParamsCodec.buildCastLoadPayload(raw = "bp=,120,x"))
        assertEquals("jb=1", TuningParamsCodec.buildCastLoadPayload(raw = "jb=1&bp=a,b,c"))
        assertEquals("jb=1", TuningParamsCodec.buildCastLoadPayload(raw = "jb=1&bp=1,2"))
    }

    @Test
    fun buildCastLoadPayloadLeavesOutAModeTheReceiverDoesNotList() {
        val receiverModes = listOf("off", "nightcore")
        assertEquals(
            "jb=1",
            TuningParamsCodec.buildCastLoadPayload(raw = "jb=1&am=swing&ai=120", receiverAudioModes = receiverModes)
        )
        assertEquals(
            "am=nightcore&ai=120",
            TuningParamsCodec.buildCastLoadPayload(raw = "am=nightcore&ai=120", receiverAudioModes = receiverModes)
        )
        // An unknown receiver list sends the mode; the receiver ignores one it cannot play.
        assertEquals("am=swing", TuningParamsCodec.buildCastLoadPayload(raw = "am=swing"))
    }

    @Test
    fun buildCastLoadPayloadCanonicalizesBranchLength() {
        assertEquals(
            "bl=30&jb=1",
            TuningParamsCodec.buildCastLoadPayload(
                raw = "lg=1&jb=1&bl=30"
            )
        )
        assertEquals(
            "bl=20",
            TuningParamsCodec.buildCastLoadPayload(
                raw = "lg=1"
            )
        )
        assertEquals(
            "bl=0",
            TuningParamsCodec.buildCastLoadPayload(
                raw = "lg=0"
            )
        )
        assertEquals(
            "bl=0",
            TuningParamsCodec.buildCastLoadPayload(
                raw = "bl=0"
            )
        )
    }

    @Test
    fun buildCastLoadPayloadKeepsLatestAudioModes() {
        assertEquals(
            "am=eight_bit",
            TuningParamsCodec.buildCastLoadPayload(
                raw = "am=eight_bit"
            )
        )
        assertEquals(
            "am=underwater",
            TuningParamsCodec.buildCastLoadPayload(
                raw = "am=underwater"
            )
        )
        assertEquals(
            "am=cathedral",
            TuningParamsCodec.buildCastLoadPayload(
                raw = "am=cathedral"
            )
        )
    }

    @Test
    fun buildCastLoadPayloadDropsInvalidThresholdAndAudioMode() {
        val payload = TuningParamsCodec.buildCastLoadPayload(
            raw = "thresh=0&jb=1&am=chipmunk"
        )

        assertEquals("jb=1", payload)
    }

    @Test
    fun buildCastLoadPayloadDropsUnknownKeys() {
        val payload = TuningParamsCodec.buildCastLoadPayload(
            raw = "jb=1&foo=bar&d=2&am=nightcore"
        )

        assertEquals("jb=1&d=2&am=nightcore", payload)
    }

    @Test
    fun buildCastLoadPayloadKeepsExplicitOffAudioMode() {
        val payload = TuningParamsCodec.buildCastLoadPayload(
            raw = "am=off"
        )

        assertEquals("am=off", payload)
    }

    @Test
    fun buildCastLoadPayloadKeepsIntensityForIntensityMode() {
        assertEquals(
            "am=vaporwave&ai=150",
            TuningParamsCodec.buildCastLoadPayload(
                raw = "am=vaporwave&ai=150"
            )
        )
    }

    @Test
    fun buildCastLoadPayloadDropsIntensityWhenDefaultOrUnsupported() {
        assertEquals(
            "am=lofi",
            TuningParamsCodec.buildCastLoadPayload(
                raw = "am=lofi&ai=150"
            )
        )
        assertEquals(
            "am=nightcore",
            TuningParamsCodec.buildCastLoadPayload(
                raw = "am=nightcore&ai=100"
            )
        )
        assertEquals(
            "jb=1",
            TuningParamsCodec.buildCastLoadPayload(
                raw = "jb=1&ai=150"
            )
        )
    }

    @Test
    fun buildCastLoadPayloadClampsIntensity() {
        assertEquals(
            "am=nightcore&ai=150",
            TuningParamsCodec.buildCastLoadPayload(
                raw = "am=nightcore&ai=200"
            )
        )
    }

    @Test
    fun buildSavedTuningParamsReturnsNullForDefaultTuning() {
        val raw = TuningParamsCodec.buildSavedTuningParams(TuningState())

        assertNull(raw)
    }

    @Test
    fun buildSavedTuningParamsEmitsOnlyNonDefaultValues() {
        val raw = TuningParamsCodec.buildSavedTuningParams(
            TuningState(
                threshold = 31,
                computedThreshold = 29,
                minProb = 12,
                maxProb = 45,
                ramp = 20,
                justBackwards = true,
                minJumpDistancePercent = 30,
                removeSequential = true,
                deletedEdgeIds = listOf(4, 9),
                anchor = AnchorParam.EdgeId(128)
            ),
            audioModeWireValue = "daycore"
        )

        assertEquals("jb=1&bl=30&sq=0&thresh=31&bp=12,45,20&d=4,9&ab=128&am=daycore", raw)
    }

    @Test
    fun buildSavedTuningParamsWritesAChosenThresholdRegardlessOfTheComputedValue() {
        val matchingComputed = TuningParamsCodec.buildSavedTuningParams(
            TuningState(threshold = 29, computedThreshold = 29, justBackwards = true)
        )
        val unknownComputed = TuningParamsCodec.buildSavedTuningParams(
            TuningState(threshold = 29, computedThreshold = null, justBackwards = true)
        )

        assertEquals("jb=1&thresh=29", matchingComputed)
        assertEquals("jb=1&thresh=29", unknownComputed)
    }

    @Test
    fun buildSavedTuningParamsOmitsThresholdWhenNoneWasChosen() {
        val raw = TuningParamsCodec.buildSavedTuningParams(
            TuningState(threshold = null, computedThreshold = 29, justBackwards = true)
        )

        assertEquals("jb=1", raw)
    }

    @Test
    fun buildSavedTuningParamsNormalizesAThresholdAboveTheMaximum() {
        val raw = TuningParamsCodec.buildSavedTuningParams(TuningState(threshold = 500))

        assertEquals("thresh=80", raw)
    }

    @Test
    fun buildSavedTuningParamsOmitsOffAndBlankAudioMode() {
        val offMode = TuningParamsCodec.buildSavedTuningParams(
            TuningState(justBackwards = true),
            audioModeWireValue = JukeboxAudioMode.Off.wireValue
        )
        val blankMode = TuningParamsCodec.buildSavedTuningParams(
            TuningState(justBackwards = true),
            audioModeWireValue = "   "
        )

        assertEquals("jb=1", offMode)
        assertEquals("jb=1", blankMode)
    }

    @Test
    fun buildSavedTuningParamsEmitsNonDefaultIntensityForIntensityMode() {
        val raw = TuningParamsCodec.buildSavedTuningParams(
            TuningState(justBackwards = true),
            audioModeWireValue = "daycore",
            audioModeIntensity = 150
        )

        assertEquals("jb=1&am=daycore&ai=150", raw)
    }

    @Test
    fun buildSavedTuningParamsOmitsDefaultIntensity() {
        val raw = TuningParamsCodec.buildSavedTuningParams(
            TuningState(justBackwards = true),
            audioModeWireValue = "daycore",
            audioModeIntensity = 100
        )

        assertEquals("jb=1&am=daycore", raw)
    }

    @Test
    fun buildSavedTuningParamsOmitsIntensityForNonIntensityOrOffMode() {
        val lofi = TuningParamsCodec.buildSavedTuningParams(
            TuningState(justBackwards = true),
            audioModeWireValue = "lofi",
            audioModeIntensity = 150
        )
        val off = TuningParamsCodec.buildSavedTuningParams(
            TuningState(justBackwards = true),
            audioModeWireValue = JukeboxAudioMode.Off.wireValue,
            audioModeIntensity = 150
        )

        assertEquals("jb=1&am=lofi", lofi)
        assertEquals("jb=1", off)
    }

    @Test
    fun buildSavedTuningParamsIntensityRoundTripsThroughParse() {
        val raw = TuningParamsCodec.buildSavedTuningParams(
            TuningState(justBackwards = true),
            audioModeWireValue = "vaporwave",
            audioModeIntensity = 65
        )
        val parsed = TuningParamsCodec.parse(raw)

        assertEquals(JukeboxAudioMode.Vaporwave, parsed?.audioMode)
        assertEquals(65, parsed?.audioModeIntensity)
    }

    @Test
    fun buildSavedTuningParamsNeverEmitsHighlightAnchor() {
        val raw = TuningParamsCodec.buildSavedTuningParams(
            TuningState(justBackwards = true, highlightAnchorBranch = true)
        )

        assertEquals("jb=1", raw)
    }

    @Test
    fun buildSavedTuningParamsRoundTripsThroughParse() {
        val raw = TuningParamsCodec.buildSavedTuningParams(
            TuningState(
                threshold = 31,
                computedThreshold = 29,
                minProb = 12,
                maxProb = 45,
                ramp = 20,
                minJumpDistancePercent = 20,
                deletedEdgeIds = listOf(4, 9),
                anchor = AnchorParam.EdgeId(128)
            ),
            audioModeWireValue = "daycore"
        )
        val parsed = TuningParamsCodec.parse(raw)

        assertEquals(31, parsed?.threshold)
        assertEquals(12, parsed?.minProbPercent)
        assertEquals(45, parsed?.maxProbPercent)
        assertEquals(20, parsed?.rampPercent)
        assertEquals(20, parsed?.minJumpDistancePercent)
        assertEquals(listOf(4, 9), parsed?.deletedEdgeIds)
        assertEquals(AnchorParam.EdgeId(128), parsed?.anchor)
        assertEquals(JukeboxAudioMode.Daycore, parsed?.audioMode)
    }

    @Test
    fun buildAudioModeParamSupportsOff() {
        assertEquals("am=off", TuningParamsCodec.buildAudioModeParam(JukeboxAudioMode.Off))
        assertEquals("am=lofi", TuningParamsCodec.buildAudioModeParam(JukeboxAudioMode.Lofi))
        assertEquals(
            "am=eight_bit",
            TuningParamsCodec.buildAudioModeParam(JukeboxAudioMode.EightBit)
        )
        assertEquals(
            "am=underwater",
            TuningParamsCodec.buildAudioModeParam(JukeboxAudioMode.Underwater)
        )
        assertEquals(
            "am=cathedral",
            TuningParamsCodec.buildAudioModeParam(JukeboxAudioMode.Cathedral)
        )
        assertEquals(
            "am=cowbell",
            TuningParamsCodec.buildAudioModeParam(JukeboxAudioMode.Cowbell)
        )
    }

    @Test
    fun buildAudioModeParamSupportsReceiverWireValues() {
        assertEquals("am=future_mode", TuningParamsCodec.buildAudioModeParam(" future_mode "))
        assertNull(TuningParamsCodec.buildAudioModeParam(" "))
    }

    @Test
    fun mergeIntoStateOnlyOverridesPresentValues() {
        val base = TuningState(
            threshold = 33,
            minProb = 12,
            maxProb = 49,
            ramp = 15,
            highlightAnchorBranch = true,
            justBackwards = true,
            minJumpDistancePercent = 30,
            removeSequential = true
        )
        val parsed = TuningParamsCodec.parse("jb=0")
        val merged = TuningParamsCodec.mergeIntoState(base, parsed)

        assertEquals(33, merged.threshold)
        assertEquals(12, merged.minProb)
        assertEquals(49, merged.maxProb)
        assertEquals(15, merged.ramp)
        assertEquals(true, merged.highlightAnchorBranch)
        assertEquals(false, merged.justBackwards)
        assertEquals(30, merged.minJumpDistancePercent)
        assertEquals(true, merged.removeSequential)
    }

    @Test
    fun parseAndMergePreserveExplicitAnyBranchLength() {
        // An explicit bl=0 on the wire (e.g. cast reset params) must override a
        // non-zero base rather than being treated as absent.
        val parsed = TuningParamsCodec.parse("jb=0&bl=0&sq=1&thresh=31&bp=18,50,10")
        val merged = TuningParamsCodec.mergeIntoState(
            TuningState(minJumpDistancePercent = 30),
            parsed
        )

        assertEquals(0, merged.minJumpDistancePercent)
    }

    @Test
    fun savedTuningParamsEquivalentTreatsEveryEmptyFormAsUntuned() {
        assertTrue(TuningParamsCodec.savedTuningParamsEquivalent(null, null))
        assertTrue(TuningParamsCodec.savedTuningParamsEquivalent("", null))
        assertTrue(TuningParamsCodec.savedTuningParamsEquivalent("zz=1", null))
    }

    @Test
    fun savedTuningParamsEquivalentIgnoresKeyOrder() {
        assertTrue(
            TuningParamsCodec.savedTuningParamsEquivalent(
                "jb=1&bl=10&am=lofi",
                "am=lofi&bl=10&jb=1"
            )
        )
    }

    @Test
    fun savedTuningParamsEquivalentAcceptsLegacySpellings() {
        // Favorites synced from the web predate the bl/jb spellings this app writes.
        assertTrue(
            TuningParamsCodec.savedTuningParamsEquivalent(
                "lg=1",
                "bl=$DEFAULT_MIN_LONG_BRANCH_PERCENT"
            )
        )
        assertTrue(TuningParamsCodec.savedTuningParamsEquivalent("lg=0", null))
        assertTrue(TuningParamsCodec.savedTuningParamsEquivalent("jb=true", "jb=1"))
        assertTrue(TuningParamsCodec.savedTuningParamsEquivalent("sq=false", null))
    }

    @Test
    fun savedTuningParamsEquivalentAcceptsExplicitlyWrittenDefaults() {
        assertTrue(
            TuningParamsCodec.savedTuningParamsEquivalent("jb=0&bl=0&sq=1&bp=18,50,10", null)
        )
    }

    @Test
    fun savedTuningParamsEquivalentFoldsAudioModeOffAndDefaultIntensity() {
        assertTrue(TuningParamsCodec.savedTuningParamsEquivalent("am=off", null))
        assertTrue(TuningParamsCodec.savedTuningParamsEquivalent("jb=1&am=off", "jb=1"))
        assertTrue(TuningParamsCodec.savedTuningParamsEquivalent("am=daycore&ai=100", "am=daycore"))
    }

    @Test
    fun savedTuningParamsEquivalentIgnoresDeletedBranches() {
        // Edge ids are positional in the rebuilt graph, so a restored list can differ
        // numerically from the saved one.
        assertTrue(TuningParamsCodec.savedTuningParamsEquivalent("jb=1&d=4,9", "jb=1"))
        assertTrue(TuningParamsCodec.savedTuningParamsEquivalent("d=4,9", "d=9,4"))
    }

    @Test
    fun savedTuningParamsEquivalentComparesTheAnchor() {
        assertTrue(TuningParamsCodec.savedTuningParamsEquivalent("ab=289-23&jb=1", "jb=1&ab=289-23"))
        assertTrue(TuningParamsCodec.savedTuningParamsEquivalent("ab=12", "ab=12"))
        assertFalse(TuningParamsCodec.savedTuningParamsEquivalent("ab=289-23", null))
        assertFalse(TuningParamsCodec.savedTuningParamsEquivalent("ab=12", null))
        assertFalse(TuningParamsCodec.savedTuningParamsEquivalent("ab=289-23", "ab=289-24"))
        assertFalse(TuningParamsCodec.savedTuningParamsEquivalent("ab=12", "ab=13"))
    }

    @Test
    fun savedTuningParamsEquivalentSeparatesRealDifferences() {
        assertFalse(TuningParamsCodec.savedTuningParamsEquivalent("thresh=45", "thresh=40"))
        assertFalse(TuningParamsCodec.savedTuningParamsEquivalent("thresh=45", null))
        assertFalse(TuningParamsCodec.savedTuningParamsEquivalent("bp=12,34,56", null))
        assertFalse(TuningParamsCodec.savedTuningParamsEquivalent("am=daycore", "am=nightcore"))
        assertFalse(TuningParamsCodec.savedTuningParamsEquivalent("am=lofi", null))
        assertFalse(
            TuningParamsCodec.savedTuningParamsEquivalent("am=daycore&ai=150", "am=daycore")
        )
    }

    @Test
    fun savedTuningParamsEquivalentSeparatesAChosenThresholdFromNoneAtAnyValue() {
        // A written threshold is a choice and an absent one is not, so the two never fold together —
        // including at whatever value the track's own threshold happens to be. What the tuning does
        // to this track is the same either way; what it means when reused is not.
        assertFalse(TuningParamsCodec.savedTuningParamsEquivalent(null, "thresh=29"))
        assertFalse(TuningParamsCodec.savedTuningParamsEquivalent("jb=1", "jb=1&thresh=29"))
        assertFalse(TuningParamsCodec.savedTuningParamsEquivalent(null, "thresh=45"))
        assertTrue(TuningParamsCodec.savedTuningParamsEquivalent("thresh=29", "thresh=29"))
    }

    @Test
    fun savedTuningParamsEquivalentNormalizesAThresholdAboveTheMaximum() {
        // A stored value past the ceiling already acted as the ceiling, so it compares as one.
        assertTrue(TuningParamsCodec.savedTuningParamsEquivalent("thresh=500", "thresh=80"))
    }
}
