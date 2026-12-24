package dev.kpui

// Made by kpui-core/scripts/webp_samples.py with ImageMagick and libwebp; do not edit by hand.
// Each file as Base64, and per frame the averages of a 4 by 4 grid (A, R, G, B premultiplied).
internal object WebpSamples {
    val bounce: String = listOf(
        "UklGRoYCAABXRUJQVlA4WAoAAAASAAAAHwAAFwAAQU5JTQYAAAD/////AABBTk1GfAAAAAAAAAMAAB8AABEAAFAAAAJWUDhMYwAA",
        "AC8fQAQQLyAQSPLnWWJDgUAS2f44IwgEktC2XFdNAAKM/n1WAa9KAuiOYuAdKGgkqaEZWIKBJgDEvH8zdBAQ0X+FbdsgY4Y3lCrR",
        "qSlWaHMIwFx5wEwBQK/FOnzS1v/9M8prFABBTk1GXgAAAAEAAAMAAAwAAAgAAFAAAANWUDhMRgAAAC8MAAIQJzC0Az9Aato2YFPF",
        "1LcAZgA3DkJQCEmSMx9AokAS+Prxx3qGiP6TDVAUNo8A8wSg6ACuGuCpCVTzZ64aPjfmCQBBTk1GVgAAAAUAAAMAAAgAAAgAAFAA",
        "AANWUDhMPQAAAC8IAAIQJzC0Az9Aato2YFPF1LcAZgA3DkJg0LaR5HhHu0CeOwIfgdU6ov+R568M7mzUQYN+0DZqcCfPXwEAQU5N",
        "RlYAAAAHAAADAAAIAAAIAABQAAADVlA4TD0AAAAvCAACECcwtAM/QGraNmBTxdS3AGYANw5CYNC2keR4R7tAnjsCH4HVOqL/keev",
        "DO5s1EGDftA2anAnz18BAEFOTUZWAAAACQAAAwAACAAACAAAUAAAA1ZQOEw9AAAALwgAAhAnMLQDP0Bq2jZgU8XUtwBmADcOQmDQ",
        "tpHkeEe7QJ47Ah+B1Tqi/5HnrwzubNRBg37QNmpwJ89fAQBBTk1GVgAAAAsAAAMAAAgAAAgAAFAAAAJWUDhMPQAAAC8IAAIQJzC0",
        "Az9Aato2YFPF1LcAZgA3DkJg0LaR5HhHu0CeOwIfgdU6ov+R568M7mzUQYN+0DZqcCfPXwEA",
    ).joinToString("")
    const val bounceWidth = 32
    const val bounceHeight = 24
    val bounceFrames: List<IntArray> = listOf(
        intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 160, 151, 113, 40, 67, 63, 48, 17, 0, 0, 0, 0, 0, 0, 0, 0, 67, 63, 48, 17, 22, 21, 15, 6, 0, 0, 0, 0, 0, 0, 0, 0, 170, 31, 83, 143, 170, 31, 83, 143, 170, 31, 83, 143, 170, 31, 83, 143),
        intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 39, 37, 28, 10, 188, 177, 133, 47, 0, 0, 0, 0, 0, 0, 0, 0, 10, 9, 7, 2, 79, 75, 56, 20, 0, 0, 0, 0, 0, 0, 0, 0, 170, 31, 83, 143, 170, 31, 83, 143, 170, 31, 83, 143, 170, 31, 83, 143),
        intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 160, 151, 113, 40, 67, 63, 48, 17, 0, 0, 0, 0, 0, 0, 0, 0, 67, 63, 48, 17, 22, 21, 15, 6, 0, 0, 0, 0, 170, 31, 83, 143, 170, 31, 83, 143, 170, 31, 83, 143, 170, 31, 83, 143),
        intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 39, 37, 28, 10, 188, 177, 133, 47, 0, 0, 0, 0, 0, 0, 0, 0, 10, 9, 7, 2, 79, 75, 56, 20, 0, 0, 0, 0, 170, 31, 83, 143, 170, 31, 83, 143, 170, 31, 83, 143, 170, 31, 83, 143),
        intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 160, 151, 113, 40, 67, 63, 48, 17, 0, 0, 0, 0, 0, 0, 0, 0, 67, 63, 48, 17, 22, 21, 15, 6, 170, 31, 83, 143, 170, 31, 83, 143, 170, 31, 83, 143, 170, 31, 83, 143),
        intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 39, 37, 28, 10, 188, 177, 133, 47, 0, 0, 0, 0, 0, 0, 0, 0, 10, 9, 7, 2, 79, 75, 56, 20, 170, 31, 83, 143, 170, 31, 83, 143, 170, 31, 83, 143, 170, 31, 83, 143),
    )

    val fade: String = listOf(
        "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",
        "a7FSTnHk3MVE487arNIm6gAAAA==",
    ).joinToString("")
    const val fadeWidth = 24
    const val fadeHeight = 24
    val fadeFrames: List<IntArray> = listOf(
        intArrayOf(8, 2, 1, 1, 84, 60, 25, 24, 97, 72, 29, 28, 15, 5, 2, 2, 84, 60, 25, 24, 245, 222, 85, 76, 250, 226, 86, 79, 121, 94, 37, 34, 97, 71, 29, 28, 250, 227, 86, 79, 253, 230, 86, 81, 136, 107, 42, 39, 15, 5, 2, 2, 121, 94, 37, 34, 136, 108, 42, 38, 27, 13, 5, 5),
        intArrayOf(8, 3, 2, 1, 84, 64, 49, 22, 97, 75, 58, 25, 15, 6, 4, 2, 84, 63, 48, 22, 245, 231, 175, 64, 250, 236, 178, 65, 121, 100, 74, 29, 97, 76, 58, 25, 250, 237, 178, 64, 253, 241, 181, 63, 136, 114, 86, 31, 15, 6, 4, 2, 121, 99, 74, 30, 136, 114, 85, 32, 27, 13, 10, 5),
        intArrayOf(8, 1, 1, 1, 84, 23, 43, 33, 97, 27, 51, 38, 15, 2, 4, 3, 84, 23, 43, 32, 245, 75, 157, 115, 250, 77, 159, 118, 121, 34, 67, 50, 97, 27, 52, 39, 250, 78, 160, 119, 253, 79, 161, 120, 136, 39, 77, 57, 15, 2, 4, 3, 121, 34, 67, 50, 136, 39, 76, 57, 27, 5, 9, 7),
        intArrayOf(8, 1, 1, 2, 84, 19, 33, 51, 97, 23, 39, 62, 15, 2, 3, 5, 84, 20, 33, 51, 245, 62, 120, 189, 250, 62, 122, 193, 121, 27, 51, 80, 97, 23, 39, 61, 250, 62, 121, 193, 253, 63, 123, 195, 136, 32, 58, 93, 15, 2, 3, 4, 121, 27, 51, 80, 136, 32, 58, 92, 27, 4, 7, 11),
    )

    val still: String = listOf(
        "UklGRtoAAABXRUJQVlA4WAoAAAAQAAAAEwAADwAAQUxQSEAAAAABJ6CmbQM2VUx9C2BGRMCnoKCRpGaDBRCAhWaAsP5VUR1E9H8C",
        "eFxUI5BdBhirBHPVwe2/ueowVgnyKgBFNfIYVlA4IHQAAAAwBACdASoUABAAPjEUiEKiISEYBAAgAwS2AE6ZQWoFUAYAB0kXlAAo",
        "P8AA/t4Sf/HatutBfCb7/8Qe+06Fs392bKaYfzxOfop7eevWNr4jPVykR4s6+JEvhFLpfm3/Gdpdc8vV4e/bf8Y2wV5fP9browAA",
        "AA==",
    ).joinToString("")
    const val stillWidth = 20
    const val stillHeight = 16
    val stillFrames: List<IntArray> = listOf(
        intArrayOf(24, 13, 9, 19, 125, 66, 50, 93, 125, 66, 50, 92, 24, 13, 9, 18, 141, 76, 55, 109, 255, 139, 100, 196, 255, 138, 99, 201, 141, 74, 56, 109, 141, 76, 55, 109, 255, 139, 100, 196, 255, 138, 99, 201, 141, 75, 56, 108, 24, 13, 9, 19, 125, 66, 50, 93, 125, 66, 50, 92, 24, 12, 9, 18),
    )
}
