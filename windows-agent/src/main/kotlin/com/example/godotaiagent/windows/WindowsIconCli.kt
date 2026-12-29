package com.example.godotaiagent.windows

import java.io.File

fun main(args: Array<String>) {
    val targetPath = args.firstOrNull() ?: "build/windows-assets/godotaiagent.ico"
    val outFile = File(targetPath)
    WindowsTheme.writeWindowsIco(outFile)
    println("Generated Windows icon: ${outFile.absolutePath} (${outFile.length()} bytes)")
}
