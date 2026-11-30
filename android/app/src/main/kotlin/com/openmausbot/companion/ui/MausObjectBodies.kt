package com.openmausbot.companion.ui

/**
 * Object outlines and eye positions from OpenMausBot 0.1.186's phone protocol.
 * Open Bot Avatar artwork, MIT, Copyright (c) 2026 Dominik Scholz.
 * Outlines and anchors use the source artwork's 100 by 100 viewBox.
 */
internal object MausObjectBodies {
    data class Body(val path: String, val eyeX: Float, val eyeY: Float, val faceScale: Float)

    val all = mapOf(
        "obj-brain" to Body(
            path = """
                M14 50C10 42 14 32 22 30C24 21 34 17 41 21C46 15 56 15 61 20C68 16 78 20 79 28
                C87 30 91 39 88 47C92 54 89 64 81 66C80 71 76 74 71 73C67 75 64 74 62 72
                C61 74 61 76 61.5 78C62 81 59 82.5 57 81.5C55.5 80.5 55 78 54 76C53 74 50 72.5 47 72.5
                C42 74 38 72 36 70C30 73 20 71 18 64C12 62 10 56 14 50Z
            """,
            eyeX = 50f,
            eyeY = 45f,
            faceScale = 0.567f,
        ),
        "obj-magnifier" to Body(
            path = """
                M41 12A29 29 0 0 1 64.44 58.08L68.50 62.13A8 8 0 0 1 75.65 64.33L87.67 76.36
                A8 8 0 0 1 76.36 87.67L64.33 75.65A8 8 0 0 1 62.13 68.50L58.08 64.44A29 29 0 1 1 41 12
                Z
            """,
            eyeX = 41f,
            eyeY = 40f,
            faceScale = 0.567f,
        ),
        "obj-sprout" to Body(
            path = """
                M49.5 19H50.5A3 3 0 0 1 53.5 22V46H46.5V22A3 3 0 0 1 49.5 19ZM49 38
                C36 41 22.5 36 17.6 23.4A1.4 1.4 0 0 1 18.4 21.6C29 17.5 41.5 21.5 49 34ZM51 30
                C57 14.5 72 8.5 82.6 11.8A1.4 1.4 0 0 1 83.5 13.4C80.5 27.5 66 35.5 51 34ZM24 44H76
                A4 4 0 0 1 80 48V54A4 4 0 0 1 76 58H24A4 4 0 0 1 20 54V48A4 4 0 0 1 24 44ZM24 56H76
                L71 84C70.4 87.5 68 90 64.5 90H35.5C32 90 29.6 87.5 29 84Z
            """,
            eyeX = 50f,
            eyeY = 71f,
            faceScale = 0.533f,
        ),
        "obj-chat" to Body(
            path = """
                M28 14H72C82 14 90 22 90 32V54C90 64 82 72 72 72H42L25 86C23.5 87.3 21.5 86 22.3 84
                L27 71.5C17 70 10 63 10 54V32C10 22 18 14 28 14Z
            """,
            eyeX = 50f,
            eyeY = 42f,
            faceScale = 0.600f,
        ),
    )
}
