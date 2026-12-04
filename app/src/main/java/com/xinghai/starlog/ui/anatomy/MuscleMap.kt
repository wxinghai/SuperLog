package com.xinghai.starlog.ui.anatomy

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xinghai.starlog.ui.theme.StarPalette
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal data class BodyView(val x: Float, val y: Float, val width: Float, val height: Float, val parts: Map<String, List<Path>>)

/** Parses once off the UI thread. Geometry is MIT MuscleMap data; paths are never mutated. */
internal object AnatomyGeometry {
    private val mutex = Mutex()
    private var cached: Map<String, BodyView>? = null
    suspend fun load(context: Context): Map<String, BodyView> = withContext(Dispatchers.IO) {
        mutex.withLock {
            cached ?: parse(context.assets.open("muscle-map.json").bufferedReader().use { it.readText() })
                .also { cached = it }
        }
    }
    private fun parse(json: String): Map<String, BodyView> = buildMap {
        val root = JSONObject(json)
        for (body in listOf("male", "female")) for (side in listOf("front", "back")) {
            val raw = root.getJSONObject(body).getJSONObject(side)
            val vb = raw.getString("vb").split(Regex("\\s+")).map { it.toFloat() }
            require(vb.size == 4 && vb[2] > 0 && vb[3] > 0)
            val parts = raw.getJSONObject("p")
            val paths = parts.keys().asSequence().associateWith { name ->
                val entries = parts.getJSONArray(name)
                (0 until entries.length()).map { PathParser().parsePathString(entries.getString(it)).toPath() }
            }
            put("$body-$side", BodyView(vb[0], vb[1], vb[2], vb[3], paths))
        }
    }
}

/** Region-level highlights, not biomechanical claims about every exercise's recruited muscles. */
internal fun highlightedParts(muscle: String): Set<String> {
    val key = muscle.lowercase()
    if (key.contains("全身") || key == "full body") {
        return setOf("chest", "abs", "biceps", "triceps", "deltoids", "quadriceps", "calves", "upper-back", "lower-back", "gluteal", "hamstring")
    }
    return buildSet {
        val withoutCalf = key.replace("小腿", "")
        val withoutForearm = key.replace("前臂", "")
        val withoutBicepFem = key.replace("股二头", "")
        if (key.contains("胸") || "chest" in key || "pect" in key) add("chest")
        if (key.contains("背") || "back" in key || "lat" in key) addAll(listOf("upper-back", "lower-back", "trapezius"))
        if (key.contains("斜方") || "trap" in key) add("trapezius")
        if (key.contains("腰")) add("lower-back")
        if (key.contains("肩") || key.contains("三角") || "shoulder" in key || "delt" in key) add("deltoids")
        if (withoutBicepFem.contains("二头") || "bicep" in key) add("biceps")
        if (key.contains("三头") || "tricep" in key) add("triceps")
        if (key.contains("前臂") || "forearm" in key) add("forearm")
        if ((withoutForearm.contains("臂") || "arm" in withoutForearm) && !key.contains("二头") && !key.contains("三头")) {
            addAll(listOf("biceps", "triceps", "forearm"))
        }
        if (key.contains("小腿") || "calf" in key || "calves" in key) addAll(listOf("calves", "tibialis"))
        if (key.contains("臀") || "glute" in key) add("gluteal")
        if (key.contains("股二头") || key.contains("腘绳") || "hamstring" in key) add("hamstring")
        if (withoutCalf.contains("腿") || key.contains("股四") || "leg" in key || "quad" in key) {
            addAll(listOf("quadriceps", "hamstring", "adductors"))
        }
        if (key.contains("腹") || key.contains("核心") || "abs" in key || "core" in key) addAll(listOf("abs", "obliques"))
    }
}

@Composable
fun MuscleMap(muscle: String, modifier: Modifier = Modifier, compact: Boolean = false, body: String = "male") {
    val context = LocalContext.current.applicationContext
    var failed by remember { mutableStateOf(false) }
    val geometry by produceState<Map<String, BodyView>?>(null, context) {
        try { value = AnatomyGeometry.load(context) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
    }
    val highlight = remember(muscle) { highlightedParts(muscle) }
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val muscleHighlight = if (dark) Color(0xFFFF8A65) else StarPalette.ActionBlue
    val neutral = if (dark) Color(0xFFD6CEC7).copy(alpha = 0.26f) else Color(0xFFB5A99F).copy(alpha = 0.34f)
    val inert = if (dark) Color(0xFFD6CEC7).copy(alpha = 0.14f) else Color(0xFFB5A99F).copy(alpha = 0.18f)
    val containerBg = when {
        compact -> Color.Transparent
        dark -> MaterialTheme.colorScheme.surfaceContainerLow
        else -> Color(0xFFFFF5EE)
    }
    val label = muscle.ifBlank { "未分类" }
    val views = geometry
    Column(modifier.background(containerBg, RoundedCornerShape(if (compact) 16.dp else 24.dp))
        .semantics { contentDescription = "$label 肌群位置图，非动作姿势演示" }.padding(if (compact) 4.dp else 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        if (views == null) Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text(if (failed) "图示不可用" else "加载图示", style = MaterialTheme.typography.labelSmall)
        } else Canvas(Modifier.weight(1f).fillMaxWidth()) {
            val front = requireNotNull(views["$body-front"])
            val back = requireNotNull(views["$body-back"])
            val selectedViews = if (!compact) listOf(front, back)
                else listOf(if (highlight.count { it in back.parts } > highlight.count { it in front.parts }) back else front)
            val slotWidth = size.width / selectedViews.size
            selectedViews.forEachIndexed { index, view ->
                val factor = minOf(slotWidth / view.width, size.height / view.height)
                withTransform({
                    translate(index * slotWidth + (slotWidth - view.width * factor) / 2, (size.height - view.height * factor) / 2)
                    scale(factor, factor, pivot = Offset.Zero)
                    translate(-view.x, -view.y)
                }) {
                    view.parts.forEach { (part, paths) ->
                        val color = if (part in highlight) muscleHighlight else if (part in setOf("head", "hair", "neck", "hands", "feet", "knees", "ankles")) inert else neutral
                        paths.forEach { drawPath(it, color) }
                    }
                }
            }
        }
        if (!compact) {
            Text("$label · 正面 / 背面", maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun MuscleMapDetail(muscle: String, artworkModifier: Modifier = Modifier) {
    var body by rememberSaveable { mutableStateOf("male") }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(body == "male", { body = "male" }, label = { Text("男性图示") })
            FilterChip(body == "female", { body = "female" }, label = { Text("女性图示") })
        }
        MuscleMap(muscle, Modifier.fillMaxWidth().height(280.dp).then(artworkModifier), body = body)
    }
}
