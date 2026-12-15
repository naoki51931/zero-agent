package com.zeroagent.app.openrouter

import com.squareup.moshi.JsonReader
import okio.Buffer

internal enum class ImageInput(val label: String) {
    SUPPORTED("対応"), UNSUPPORTED("非対応"), UNKNOWN("未確認")
}

internal enum class Listing(val label: String) {
    PRESENT("掲載あり"), ABSENT("掲載なし（設定は保持）"), UNKNOWN("未確認")
}

internal data class Evidence(
    val listing: Listing = Listing.UNKNOWN,
    val image: ImageInput = ImageInput.UNKNOWN
)

internal data class Catalog(val models: List<OpenRouterModel>, val evidence: Evidence)

// Owned by the UI thread. Selection changes invalidate evidence even on A → B → A.
// A newer load also supersedes the old picker, progress and failure state.
internal class CatalogLoads {
    class Request(val selected: String?, val manual: Boolean)
    private var latest: Request? = null
    private var eligible: Request? = null

    fun begin(id: String, manual: Boolean): Request {
        val request = Request(id.takeIf { manual && validId(it) }, manual)
        latest = request
        eligible = request
        return request
    }

    fun selectionChanged() { eligible = null }

    fun finish(request: Request, current: String, result: Catalog?, apply: (Catalog?, Evidence?) -> Unit) {
        if (request !== latest) return
        latest = null
        val show = request === eligible && request.selected == current
        eligible = null
        apply(result, if (show) result?.evidence ?: Evidence() else null)
    }
}

private fun validId(id: String) = id.isNotEmpty() && id.none { it.isWhitespace() || it.isISOControl() }

private fun imageInput(row: Map<*, *>): ImageInput {
    val architecture = row["architecture"] as? Map<*, *>
    val inputs = architecture?.get("input_modalities") as? List<*> ?: return ImageInput.UNKNOWN
    if (inputs.isEmpty() || inputs.distinct().size != inputs.size) return ImageInput.UNKNOWN
    for (input in inputs) {
        when (input) {
            "image", "text", "audio", "file", "video" -> Unit
            else -> return ImageInput.UNKNOWN
        }
    }
    return if ("image" in inputs) ImageInput.SUPPORTED else ImageInput.UNSUPPORTED
}

internal fun manualCatalog(body: String, selected: String?, code: Int, partial: Boolean): Catalog {
    require(code == 200 && !partial)
    val reader = JsonReader.of(Buffer().writeUtf8(body))
    val root = reader.readJsonValue() as? Map<*, *> ?: error("Invalid catalog")
    require(reader.peek() == JsonReader.Token.END_DOCUMENT)
    val rows = root["data"] as? List<*> ?: error("Missing catalog")
    require(rows.isNotEmpty() && !root.containsKey("error"))
    for (key in listOf("has_more", "hasMore", "partial", "truncated")) {
        require(key !in root || root[key] == false)
    }
    for (key in listOf("next", "next_cursor", "nextCursor", "pagination", "links", "cursor")) {
        require(root[key] == null)
    }
    for (key in listOf("total", "total_count")) {
        require(key !in root || root[key] == rows.size.toDouble())
    }
    val ids = mutableSetOf<String>()
    var evidence = if (selected != null && validId(selected)) Evidence(Listing.ABSENT) else Evidence()
    val models = rows.map { row ->
        require(row is Map<*, *>)
        val id = row["id"]
        require(id is String && validId(id) && ids.add(id))
        if (id == selected) evidence = Evidence(Listing.PRESENT, imageInput(row))
        OpenRouterModel(id, row["name"] as? String ?: id)
    }
    return Catalog(models.sortedBy { it.name.lowercase() }, evidence)
}
