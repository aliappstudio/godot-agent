package com.example.godotaiagent.core

object SecretUtils {
    fun maskSecret(secret: String): String {
        if (secret.isBlank()) return "Not configured"
        if (secret.length <= 8) return "••••••••"
        return "${secret.take(4)}••••••••${secret.takeLast(4)}"
    }

    fun scrubSecrets(message: String, knownSecrets: Collection<String>): String {
        var clean = message
        knownSecrets.filter { it.length >= 6 }.forEach { secret ->
            clean = clean.replace(secret, "[REDACTED]")
        }
        return clean
    }
}
