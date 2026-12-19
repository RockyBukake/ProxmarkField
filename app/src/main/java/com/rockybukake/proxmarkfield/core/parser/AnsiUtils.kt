package com.rockybukake.proxmarkfield.core.parser

object AnsiUtils {
    private val ansiRegex = Regex("\u001B\\[[0-9;?]*[ -/]*[@-~]")
    private val oscRegex = Regex("\u001B\\][^\u0007]*(?:\u0007|\u001B\\\\)")
    private val prefixTreeRegex = Regex("^[\\s\u2502\u251c\u2514\u2500]+")
    private val statusTagRegex = Regex("^\\[[=+!*?#.-]\\]\\s*")

    fun stripAnsi(input: String): String {
        if (input.isEmpty()) return input
        return ansiRegex.replace(oscRegex.replace(input, ""), "")
    }

    fun cleanLine(line: String): String =
        stripAnsi(line)
            .replace(prefixTreeRegex, "")
            .replace(statusTagRegex, "")
            .replace(prefixTreeRegex, "")
            .trim()

    fun cleanLines(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return stripAnsi(raw)
            .replace("\r\n", "\n")
            .split('\n')
            .map { cleanLine(it) }
            .filter { it.isNotEmpty() }
    }
}
