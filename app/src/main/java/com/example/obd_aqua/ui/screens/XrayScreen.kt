package com.example.obd_aqua.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.example.obd_aqua.diagnostics.DiagnosticsManager
import com.example.obd_aqua.obd.dtc.DtcDescriptions
import com.example.obd_aqua.obd.xray.XrayMap
import com.example.obd_aqua.ui.nav.XrayRoute
import com.google.android.filament.Engine
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.romainguy.kotlin.math.Float3
import io.github.sceneview.SceneView
import io.github.sceneview.createDefaultCameraManipulator
import io.github.sceneview.model.ModelInstance
import io.github.sceneview.rememberCameraManipulator
import io.github.sceneview.rememberEngine
import io.github.sceneview.rememberModelInstance
import io.github.sceneview.rememberModelLoader
import io.github.sceneview.rememberRenderInvalidator
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

@HiltViewModel
class XrayViewModel @Inject constructor(
    savedState: SavedStateHandle,
    val map: XrayMap,
    val descriptions: DtcDescriptions,
    diagnostics: DiagnosticsManager,
) : ViewModel() {
    val initialCode: String? = savedState.toRoute<XrayRoute>().code

    /** Codes the car reported in this session (stored, pending, permanent), for quick switching. */
    val carCodes: StateFlow<List<String>> = diagnostics.state
        .map { s -> listOfNotNull(s.stored, s.pending, s.permanent).flatMap { it.codes }.distinct() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
}

/** Where the camera looks from: [target] in the glTF frame (+Y up, +Z car front, +X car left). */
private data class Focus(val target: Float3, val eye: Float3, val radius: Float)

private val OVERVIEW = run {
    val target = Float3(0f, 0.6f, 0.05f)
    val radius = 5.6f
    Focus(target, along(target, Float3(-0.62f, 0.45f, 0.65f), radius), radius)
}

/** [from] moved [distance] along [direction]. Written out: kotlin-math's inline operators target JVM 21. */
private fun along(from: Float3, direction: Float3, distance: Float): Float3 {
    val k = distance / sqrt(direction.x * direction.x + direction.y * direction.y + direction.z * direction.z)
    return Float3(from.x + direction.x * k, from.y + direction.y * k, from.z + direction.z * k)
}

/** Frames the union of [parts]' bounding boxes, looking from the side of the car they sit on. */
private fun focusOn(parts: List<XrayMap.Part>): Focus {
    if (parts.isEmpty()) return OVERVIEW
    val lo = FloatArray(3) { i -> parts.minOf { it.center[i] - it.size[i] / 2 } }
    val hi = FloatArray(3) { i -> parts.maxOf { it.center[i] + it.size[i] / 2 } }
    val target = Float3((lo[0] + hi[0]) / 2, (lo[1] + hi[1]) / 2, (lo[2] + hi[2]) / 2)
    val diag = sqrt((0..2).sumOf { ((hi[it] - lo[it]) * (hi[it] - lo[it])).toDouble() }).toFloat()
    // at least 1.5 m back, so a small sensor is seen in place on the engine, not on its own
    val radius = min(4.5f, max(1.5f, diag * 2.6f))
    // From the side the part is on (right-hand drive: default to the driver's side, -X), from the
    // front for engine bay parts and from behind for parts in the rear, and from above.
    val side = if (abs(target.x) > 0.2f) (if (target.x > 0) 0.75f else -0.75f) else -0.45f
    val fromFront = if (target.z > -0.3f) 0.7f else -0.7f
    return Focus(target, along(target, Float3(side, 0.85f, fromFront), radius), radius)
}

// Highlight colours (linear RGB): first cause red-orange, then orange, then amber; the cause the
// user picked shows bright green (the actuators are blue, so not cyan).
private val RANK_COLORS = listOf(Float3(1f, 0.12f, 0.02f), Float3(1f, 0.38f, 0f), Float3(1f, 0.72f, 0.05f))
private val SELECTED_COLOR = Float3(0.2f, 1f, 0.05f)
private const val BODY_FADED_ALPHA = 0.07f
private const val DIM = 0.35f
private const val DEFAULT_PRIORITY = 4

/**
 * Colours the parts for the current highlight, straight on the Filament material instances (each
 * part has its own). Highlighted parts skip the depth test and draw last, so they show through
 * whatever is in front of them; the rest are dimmed and the body fades.
 */
private fun applyHighlight(
    engine: Engine,
    instance: ModelInstance,
    map: XrayMap,
    rankOf: Map<String, Int>,
    selected: Set<String>,
) {
    val asset = instance.asset
    val rm = engine.renderableManager
    val anything = rankOf.isNotEmpty() || selected.isNotEmpty()
    for (entity in instance.entities) {
        if (!rm.hasComponent(entity)) continue
        val part = asset.getName(entity)?.let { map.parts[it] } ?: continue
        val ri = rm.getInstance(entity)
        val base = part.color
        val rank = rankOf[part.id]
        val on = part.id in selected || rank != null
        val rgba: FloatArray = when {
            part.id in selected -> floatArrayOf(SELECTED_COLOR.x, SELECTED_COLOR.y, SELECTED_COLOR.z, 1f)
            rank != null -> RANK_COLORS[min(rank, RANK_COLORS.lastIndex)].let { floatArrayOf(it.x, it.y, it.z, 1f) }
            !anything -> floatArrayOf(base[0], base[1], base[2], base[3])
            part.isBody -> floatArrayOf(base[0], base[1], base[2], min(base[3], BODY_FADED_ALPHA))
            else -> floatArrayOf(base[0] * DIM, base[1] * DIM, base[2] * DIM, base[3])
        }
        rm.setPriority(ri, if (on) 7 else DEFAULT_PRIORITY)
        for (p in 0 until rm.getPrimitiveCount(ri)) {
            val mi = rm.getMaterialInstanceAt(ri, p)
            // gltfio's materials all have baseColorFactor. (getMaterial() is null on instances
            // fetched from the RenderableManager, so it can't be checked first.)
            mi.setParameter("baseColorFactor", rgba[0], rgba[1], rgba[2], rgba[3])
            mi.setDepthCulling(!on)
        }
    }
}

@Composable
private fun XrayView(
    map: XrayMap,
    rankOf: Map<String, Int>,
    selected: Set<String>,
    focus: Focus,
    modifier: Modifier = Modifier,
) {
    val engine = rememberEngine()
    val modelLoader = rememberModelLoader(engine)
    val instance = rememberModelInstance(modelLoader, XrayMap.MODEL_ASSET)
    val invalidator = rememberRenderInvalidator()
    // A new target or radius builds a new manipulator; SceneView glides the camera to it.
    val manipulator = rememberCameraManipulator(
        orbitRadius = focus.radius,
        targetPosition = focus.target,
        creator = { createDefaultCameraManipulator(eyePosition = focus.eye, targetPosition = focus.target) },
    )
    LaunchedEffect(instance, rankOf, selected) {
        val loaded = instance ?: return@LaunchedEffect
        applyHighlight(engine, loaded, map, rankOf, selected)
        invalidator.requestRender()
    }
    SceneView(
        modifier = modifier,
        engine = engine,
        modelLoader = modelLoader,
        // the parts list's coordinates are the model's own: keep the model where it was authored
        autoCenterContent = false,
        cameraManipulator = manipulator,
        renderInvalidator = invalidator,
    ) {
        instance?.let { ModelNode(modelInstance = it, autoAnimate = false) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun XrayScreen(viewModel: XrayViewModel = hiltViewModel()) {
    val map = viewModel.map
    val carCodes by viewModel.carCodes.collectAsStateWithLifecycle()
    var code by rememberSaveable { mutableStateOf(viewModel.initialCode) }
    var inf by rememberSaveable(code) { mutableStateOf<String?>(null) }
    var selectedKey by rememberSaveable(code, inf) { mutableStateOf<String?>(null) }

    val resolution = remember(code, inf) { code?.let { map.resolve(it, inf) } }
    val causes = resolution?.causes.orEmpty()
    val selectedIds: Set<String> = remember(selectedKey, causes) {
        val key = selectedKey ?: return@remember emptySet()
        causes.firstOrNull { (it.group ?: it.partIds.first()) == key }?.partIds?.toSet() ?: setOf(key)
    }
    val rankOf = resolution?.rankOf.orEmpty()
    val focus = remember(selectedIds, causes) {
        val ids = selectedIds.ifEmpty { causes.firstOrNull()?.partIds?.toSet().orEmpty() }
        if (ids.isEmpty()) OVERVIEW else focusOn(ids.mapNotNull { map.parts[it] })
    }
    var overview by remember { mutableStateOf(false) }
    LaunchedEffect(focus) { overview = false }

    Column(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxWidth().weight(0.55f)) {
            XrayView(map, rankOf, selectedIds, if (overview) OVERVIEW else focus, Modifier.fillMaxSize())
            Text(
                "Positions are approximate",
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
                modifier = Modifier.align(Alignment.TopStart).padding(8.dp)
                    .clip(RoundedCornerShape(4.dp)).background(Color(0x99000000)).padding(horizontal = 6.dp, vertical = 2.dp),
            )
            SmallFloatingActionButton(
                onClick = { overview = !overview },
                modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp),
            ) { Icon(Icons.Filled.CenterFocusStrong, contentDescription = if (overview) "Back to the part" else "Whole car") }
        }
        LazyColumn(
            Modifier.fillMaxWidth().weight(0.45f),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val chips = (listOfNotNull(code) + carCodes).distinct()
            if (chips.isNotEmpty()) item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    chips.forEach { c ->
                        FilterChip(selected = c == code, onClick = { code = if (c == code) null else c },
                            label = { Text(c, fontFamily = FontFamily.Monospace) })
                    }
                }
            }
            if (resolution == null) {
                item {
                    Text(
                        "Open a code from Health with \"Show on car\", or pick a part below.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                partBrowser(map, selectedKey) { selectedKey = it }
                return@LazyColumn
            }
            item {
                val description = viewModel.descriptions[resolution.code]?.text ?: DtcDescriptions.category(resolution.code)
                Text(resolution.code, style = MaterialTheme.typography.titleLarge, fontFamily = FontFamily.Monospace)
                Text(description, style = MaterialTheme.typography.bodyLarge)
                val how = when (resolution.match) {
                    XrayMap.Match.CODE -> "Most likely causes first. Tap one to look at it."
                    XrayMap.Match.INF -> "INF ${resolution.inf}: ${resolution.infOptions[resolution.inf]}"
                    XrayMap.Match.PREFIX -> "No entry for this exact code; showing the usual parts for ${resolution.prefix}xx codes."
                    XrayMap.Match.NONE -> "No parts in the model for this code."
                }
                Text(how, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                resolution.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary) }
            }
            if (resolution.infOptions.isNotEmpty()) item {
                Text("Toyota INF code (needs Toyota's tool to read):", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = inf == null, onClick = { inf = null }, label = { Text("Unknown") })
                    resolution.infOptions.keys.forEach { k ->
                        FilterChip(selected = inf == k, onClick = { inf = k }, label = { Text("INF $k") })
                    }
                }
            }
            items(causes.size) { i ->
                val cause = causes[i]
                val key = cause.group ?: cause.partIds.first()
                CauseRow(i, cause, map, selected = key == selectedKey) { selectedKey = if (key == selectedKey) null else key }
            }
            if (resolution.notModelled.isNotEmpty()) item {
                HorizontalDivider()
                Text("Also check (not in the model)", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 6.dp))
                resolution.notModelled.forEach { nm ->
                    val near = nm.near?.let { map.parts[it]?.displayName }
                    Text(
                        "• ${nm.name}" + (near?.let { " (near the $it)" } ?: ""),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.clickable(enabled = nm.near != null) { selectedKey = nm.near },
                    )
                }
            }
        }
    }
}

@Composable
private fun CauseRow(rank: Int, cause: XrayMap.Cause, map: XrayMap, selected: Boolean, onClick: () -> Unit) {
    val parts = cause.partIds.mapNotNull { map.parts[it] }
    val title = when {
        parts.size == 1 -> parts.single().displayName
        cause.group != null -> groupName(cause.group!!, parts.size)
        else -> parts.joinToString { it.displayName }
    }
    val swatch = if (selected) SELECTED_COLOR else RANK_COLORS[min(rank, RANK_COLORS.lastIndex)]
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
            .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer)
            .clickable(onClick = onClick).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(12.dp).clip(CircleShape).background(srgb(swatch)))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text("${rank + 1}. $title", style = MaterialTheme.typography.titleSmall)
            Text(cause.why, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (selected) {
                parts.firstOrNull()?.let {
                    Text(it.location, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
                }
            }
        }
        Spacer(Modifier.width(8.dp))
        WeightBar(cause.weight)
    }
}

@Composable
private fun WeightBar(weight: Double) {
    Column(horizontalAlignment = Alignment.End) {
        Text("${(weight * 100).toInt()}%", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
        Box(Modifier.width(48.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(MaterialTheme.colorScheme.outlineVariant)) {
            Box(Modifier.fillMaxHeight().width((48 * weight).dp.coerceAtLeast(2.dp)).background(MaterialTheme.colorScheme.primary))
        }
    }
}

private fun groupName(group: String, n: Int): String = when (group) {
    "injectors" -> "Fuel injectors (all $n)"
    "ignition_coils" -> "Ignition coils (all $n)"
    "hv_battery_blocks" -> "Hybrid battery blocks (all $n)"
    "wheel_speed_sensors" -> "Wheel speed sensors (all $n)"
    "brakes" -> "Brakes (all $n)"
    else -> group.replace('_', ' ').replaceFirstChar { it.uppercase() }
}

/** Linear colour to the sRGB the UI draws with, so the swatch matches the 3D highlight. */
private fun srgb(c: Float3): Color {
    fun enc(v: Float) = if (v <= 0.0031308f) v * 12.92f else (1.055f * Math.pow(v.toDouble(), 1 / 2.4).toFloat() - 0.055f)
    return Color(enc(c.x).coerceIn(0f, 1f), enc(c.y).coerceIn(0f, 1f), enc(c.z).coerceIn(0f, 1f))
}

private val SYSTEM_NAMES = linkedMapOf(
    "engine" to "Engine", "intake" to "Intake", "fuel" to "Fuel", "ignition" to "Ignition", "exhaust" to "Exhaust",
    "egr" to "EGR", "evap" to "EVAP", "cooling" to "Cooling", "hybrid" to "Hybrid system", "electrical" to "12 V electrical",
    "brakes" to "Brakes", "chassis" to "Wheels", "body" to "Body",
)

private fun androidx.compose.foundation.lazy.LazyListScope.partBrowser(
    map: XrayMap,
    selected: String?,
    onSelect: (String?) -> Unit,
) {
    val bySystem = map.parts.values.groupBy { it.system }
    val order = SYSTEM_NAMES.keys + (bySystem.keys - SYSTEM_NAMES.keys)
    for (system in order) {
        val parts = bySystem[system]?.sortedBy { it.displayName } ?: continue
        item(key = "h_$system") {
            Text(SYSTEM_NAMES[system] ?: system, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 6.dp))
        }
        items(parts, key = { it.id }) { part ->
            val on = part.id == selected
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp))
                    .background(if (on) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                    .clickable { onSelect(if (on) null else part.id) }.padding(horizontal = 8.dp, vertical = 6.dp),
            ) {
                Text(part.displayName, style = MaterialTheme.typography.bodyMedium)
                if (on) Text(part.location, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
