package com.xinghai.starlog.domain

internal val documentPickerTypes = arrayOf("text/*", "application/json", "application/yaml", "application/x-yaml",
    "application/vnd.oai.openapi", "application/vnd.oai.openapi+json", "application/vnd.oai.openapi+yaml", "application/octet-stream")

internal fun textDocumentType(name: String, mimeType: String): String? {
    val mime = mimeType.substringBefore(';').trim().lowercase()
    return when (name.substringAfterLast('.', "").lowercase()) {
        "json" -> "application/json"
        "yaml", "yml" -> "application/yaml"
        "md", "markdown" -> "text/markdown"
        "txt" -> "text/plain"
        else -> when {
            mime == "application/json" || mime.endsWith("+json") -> "application/json"
            mime in setOf("application/yaml", "application/x-yaml", "text/yaml", "text/x-yaml") || mime.endsWith("+yaml") -> "application/yaml"
            mime == "text/markdown" -> mime
            mime.startsWith("text/") || mime == "application/vnd.oai.openapi" -> "text/plain"
            else -> null
        }
    }
}
