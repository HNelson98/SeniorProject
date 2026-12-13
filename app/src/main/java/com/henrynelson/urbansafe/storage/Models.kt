package com.henrynelson.urbansafe.storage

import org.json.JSONArray
import org.json.JSONObject

/** R-39: the five document categories. */
enum class Category(val label: String) {
    IDENTITY("Identity"),
    INSURANCE("Insurance"),
    HEALTH("Health"),
    LEGAL("Legal"),
    OTHER("Other"),
}

data class DocumentEntry(
    val id: String,
    val name: String,
    val category: Category,
    val mimeType: String,
    val plainSize: Long,
    val storedSize: Long,
    val addedAt: Long,
) {
    val isPdf get() = mimeType == MIME_PDF

    companion object {
        const val MIME_PDF = "application/pdf"
        const val MIME_JPEG = "image/jpeg"
        const val MIME_PNG = "image/png"
    }
}

/** R-20: the five kinds of emergency information. */
enum class EmergencyCategory(val label: String, val singular: String) {
    INSURANCE("Insurance", "insurance ID"),
    CONTACTS("Emergency contacts", "contact"),
    CONDITIONS("Medical conditions", "condition"),
    ALLERGIES("Allergies", "allergy"),
    MEDICATIONS("Medications", "medication"),
}

data class EmergencyEntry(
    val id: String,
    val category: EmergencyCategory,
    val label: String,
    val value: String,
    val inQuickAccess: Boolean,
)

/** JSON codec for the encrypted index and emergency files. Plaintext only in memory. */
object VaultJson {
    private const val VERSION = 1

    fun encodeDocuments(entries: List<DocumentEntry>): ByteArray {
        val array = JSONArray()
        entries.forEach { e ->
            array.put(
                JSONObject()
                    .put("id", e.id)
                    .put("name", e.name)
                    .put("category", e.category.name)
                    .put("mime", e.mimeType)
                    .put("plainSize", e.plainSize)
                    .put("storedSize", e.storedSize)
                    .put("addedAt", e.addedAt),
            )
        }
        return JSONObject().put("v", VERSION).put("documents", array).toString().toByteArray()
    }

    fun decodeDocuments(bytes: ByteArray): List<DocumentEntry> {
        val array = JSONObject(String(bytes)).getJSONArray("documents")
        return (0 until array.length()).map { i ->
            val o = array.getJSONObject(i)
            DocumentEntry(
                id = o.getString("id"),
                name = o.getString("name"),
                category = enumOrDefault(o.getString("category"), Category.OTHER),
                mimeType = o.getString("mime"),
                plainSize = o.getLong("plainSize"),
                storedSize = o.getLong("storedSize"),
                addedAt = o.getLong("addedAt"),
            )
        }
    }

    fun encodeEmergency(entries: List<EmergencyEntry>): ByteArray {
        val array = JSONArray()
        entries.forEach { e ->
            array.put(
                JSONObject()
                    .put("id", e.id)
                    .put("category", e.category.name)
                    .put("label", e.label)
                    .put("value", e.value)
                    .put("quick", e.inQuickAccess),
            )
        }
        return JSONObject().put("v", VERSION).put("entries", array).toString().toByteArray()
    }

    fun decodeEmergency(bytes: ByteArray): List<EmergencyEntry> {
        val array = JSONObject(String(bytes)).getJSONArray("entries")
        return (0 until array.length()).map { i ->
            val o = array.getJSONObject(i)
            EmergencyEntry(
                id = o.getString("id"),
                category = enumOrDefault(o.getString("category"), EmergencyCategory.CONDITIONS),
                label = o.getString("label"),
                value = o.getString("value"),
                inQuickAccess = o.getBoolean("quick"),
            )
        }
    }

    private inline fun <reified T : Enum<T>> enumOrDefault(name: String, default: T): T =
        enumValues<T>().firstOrNull { it.name == name } ?: default
}
