import com.techgorb.iptv.nativeapp.provider.ProgressiveResumePolicy

fun main() {
    val noValidator = ProgressiveResumePolicy.createPlan(165_433_224L, false, false)
        ?: error("missing no-validator resume plan")
    check(noValidator.overlapBytes == 64 * 1024)
    check(noValidator.rangeStart == 165_433_224L - 64L * 1024L)
    check(!noValidator.usesValidator)
    check(ProgressiveResumePolicy.isExpectedRangeStart(noValidator, noValidator.rangeStart))
    check(!ProgressiveResumePolicy.isExpectedRangeStart(noValidator, 165_433_224L))
    check(ProgressiveResumePolicy.isUsableRangeTotal(noValidator, 1_540_884_717L))
    check(!ProgressiveResumePolicy.isUsableRangeTotal(noValidator, noValidator.previousBytes))
    check(!ProgressiveResumePolicy.isUsableRangeTotal(noValidator, noValidator.previousBytes - 1))
    check(ProgressiveResumePolicy.isUsableRangeWindow(
        noValidator, noValidator.rangeStart, 1_540_884_716L, 1_540_884_717L, 1_540_884_716L - noValidator.rangeStart + 1L
    ))
    check(!ProgressiveResumePolicy.isUsableRangeWindow(
        noValidator, noValidator.rangeStart + 1L, 1_540_884_716L, 1_540_884_717L, 1_540_819_068L
    ))
    check(!ProgressiveResumePolicy.isUsableRangeWindow(
        noValidator, noValidator.rangeStart, noValidator.previousBytes - 1L, 1_540_884_717L, 65_536L
    ))
    check(!ProgressiveResumePolicy.isUsableRangeWindow(
        noValidator, noValidator.rangeStart, 1_540_884_716L, 1_540_884_717L, 1L
    ))
    // Unknown Content-Length is permitted only because the final streamed byte
    // count is checked against the declared total before the file is finalized.
    check(ProgressiveResumePolicy.isUsableRangeWindow(
        noValidator, noValidator.rangeStart, 1_540_884_716L, 1_540_884_717L, -1L
    ))
    check(!ProgressiveResumePolicy.isUsableRangeWindow(
        noValidator, null, 1_540_884_716L, 1_540_884_717L, -1L
    ))
    check(!ProgressiveResumePolicy.isUsableRangeWindow(
        noValidator, noValidator.rangeStart, 1_540_884_717L, 1_540_884_717L, -1L
    ))
    check(!ProgressiveResumePolicy.isUsableRangeWindow(
        noValidator, noValidator.rangeStart, 1_540_884_716L, null, -1L
    ))
    check(!ProgressiveResumePolicy.isUsableRangeWindow(
        noValidator, noValidator.rangeStart, 1_540_884_716L, 1_540_884_717L, 65_536L
    ))

    val smallPartial = ProgressiveResumePolicy.createPlan(128L, false, false)
        ?: error("missing small partial plan")
    check(smallPartial.overlapBytes == 128)
    check(smallPartial.rangeStart == 0L)

    val withValidator = ProgressiveResumePolicy.createPlan(165_433_224L, true, false)
        ?: error("missing validator resume plan")
    check(withValidator.overlapBytes == 0)
    check(withValidator.rangeStart == 165_433_224L)
    check(withValidator.usesValidator)

    check(ProgressiveResumePolicy.createPlan(165_433_224L, false, true) == null)
    check(ProgressiveResumePolicy.createPlan(0L, false, false) == null)

    val expected = byteArrayOf(1, 2, 3, 4)
    check(ProgressiveResumePolicy.overlapMatches(expected, byteArrayOf(1, 2, 3, 4)))
    check(!ProgressiveResumePolicy.overlapMatches(expected, byteArrayOf(1, 2, 9, 4)))
    check(!ProgressiveResumePolicy.overlapMatches(expected, byteArrayOf(1, 2, 3)))
    check(!ProgressiveResumePolicy.overlapMatches(byteArrayOf(), byteArrayOf()))

    println("PASS: progressive resume planning, validator mode, overlap mode and byte matching")
}
