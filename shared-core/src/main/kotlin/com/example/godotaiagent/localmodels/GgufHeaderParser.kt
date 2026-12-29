package com.example.godotaiagent.localmodels

import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.InputStream

data class GgufInspectionResult(
    val isValidGguf: Boolean,
    val formatVersion: Int,
    val tensorCount: Long,
    val architecture: String,
    val modelName: String,
    val quantizationHint: String
)

object GgufHeaderParser {

    private const val GGUF_MAGIC_LE = 0x46554747 // 'G','G','U','F' in little-endian

    fun inspect(input: InputStream, fileName: String): GgufInspectionResult {
        val quantFromName = detectQuantizationFromName(fileName)
        return try {
            val bis = BufferedInputStream(input, 65536)
            val dis = DataInputStream(bis)
            val magic = readIntLE(dis)
            if (magic != GGUF_MAGIC_LE) {
                return GgufInspectionResult(
                    isValidGguf = false,
                    formatVersion = 0,
                    tensorCount = 0,
                    architecture = "Unknown",
                    modelName = fileName,
                    quantizationHint = quantFromName
                )
            }
            val version = readIntLE(dis)
            val tensorCount = if (version >= 2) readLongLE(dis) else readIntLE(dis).toLong()
            val kvCount = if (version >= 2) readLongLE(dis) else readIntLE(dis).toLong()

            var arch = "llama/gguf"
            var name = fileName.substringBeforeLast('.')
            val maxKvToScan = kvCount.coerceAtMost(48L).toInt()
            for (i in 0 until maxKvToScan) {
                val key = readGgufString(dis) ?: break
                val valueType = readIntLE(dis)
                when (valueType) {
                    8 -> { // GGUF_TYPE_STRING
                        val strVal = readGgufString(dis) ?: break
                        when (key) {
                            "general.architecture" -> arch = strVal
                            "general.name" -> name = strVal
                        }
                    }
                    4, 5, 6 -> readIntLE(dis)
                    0, 1, 7 -> dis.readUnsignedByte()
                    2, 3 -> {
                        dis.readUnsignedByte()
                        dis.readUnsignedByte()
                    }
                    10, 11, 12 -> readLongLE(dis)
                    9 -> break
                    else -> break
                }
            }

            GgufInspectionResult(
                isValidGguf = true,
                formatVersion = version,
                tensorCount = tensorCount,
                architecture = arch,
                modelName = name,
                quantizationHint = quantFromName
            )
        } catch (_: EOFException) {
            GgufInspectionResult(false, 0, 0, "Truncated", fileName, quantFromName)
        } catch (_: Exception) {
            GgufInspectionResult(false, 0, 0, "Unknown", fileName, quantFromName)
        }
    }

    private fun detectQuantizationFromName(fileName: String): String {
        val upper = fileName.uppercase()
        val quants = listOf("Q2_K", "Q3_K", "Q4_0", "Q4_K_M", "Q4_K_S", "Q5_K_M", "Q6_K", "Q8_0", "F16", "INT4")
        return quants.firstOrNull { upper.contains(it) } ?: "Detected from binary"
    }

    private fun readIntLE(dis: DataInputStream): Int {
        val b0 = dis.readUnsignedByte()
        val b1 = dis.readUnsignedByte()
        val b2 = dis.readUnsignedByte()
        val b3 = dis.readUnsignedByte()
        return (b3 shl 24) or (b2 shl 16) or (b1 shl 8) or b0
    }

    private fun readLongLE(dis: DataInputStream): Long {
        var res = 0L
        for (i in 0 until 8) {
            res = res or (dis.readUnsignedByte().toLong() shl (8 * i))
        }
        return res
    }

    private fun readGgufString(dis: DataInputStream): String? {
        val len = readLongLE(dis)
        if (len < 0 || len > 16384) return null
        val bytes = ByteArray(len.toInt())
        dis.readFully(bytes)
        return String(bytes, Charsets.UTF_8)
    }
}
