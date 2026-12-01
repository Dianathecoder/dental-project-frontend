package com.example.dynalar_frontend_v1.ui.screens.odontogram

import android.os.Handler
import android.os.Looper
import android.view.InputDevice
import android.view.MotionEvent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.dynalar_frontend_v1.R
import com.example.dynalar_frontend_v1.model.odontogram.OdontogramEntry
import com.google.android.filament.utils.Manipulator
import io.github.sceneview.Scene
import io.github.sceneview.SceneView
import io.github.sceneview.gesture.CameraGestureDetector
import io.github.sceneview.math.Direction
import io.github.sceneview.math.Position
import io.github.sceneview.node.CameraNode
import io.github.sceneview.node.ModelNode
import io.github.sceneview.rememberCameraNode
import io.github.sceneview.rememberEngine
import io.github.sceneview.rememberModelLoader
import io.github.sceneview.rememberNodes
import io.github.sceneview.rememberOnGestureListener
import kotlin.math.exp
import kotlin.math.sqrt

private const val MODEL_ASSET = "models/odontograma.glb"

// El modelo se escala a un cubo de 1 unidad centrado en el origen.
// Los incisivos miran hacia +Z y la arcada superior hacia +Y.
private val CAMERA_HOME = Position(x = 0f, y = 0.1f, z = 1.8f)
private val CAMERA_TARGET = Position(x = 0f, y = 0f, z = 0f)

// Límites del zoom (distancia de la cámara al centro del modelo).
private const val MIN_CAMERA_DISTANCE = 0.6f
private const val MAX_CAMERA_DISTANCE = 4.5f

// Sensibilidad de los gestos.
private const val ORBIT_SPEED = 0.006f
private const val ZOOM_SPEED = 0.05f
private const val PINCH_ZOOM_FACTOR = 0.1f
private const val WHEEL_ZOOM_FACTOR = 2f

// Cuanto más alto, más rápido alcanza la cámara su destino (10–16 es un buen rango).
private const val CAMERA_SMOOTHING = 12f

private val TOOTH_NAME_REGEX = Regex("""Tooth_(\d{2})""")

/**
 * Visor 3D del odontograma.
 *
 * Navegación con los gestos nativos de SceneView/Filament (modo ORBIT):
 * - Un dedo (o clic izquierdo) arrastrando: girar alrededor del modelo.
 * - Pellizcar (o rueda del ratón): acercar y alejar, con límites.
 * - Dos dedos (o clic derecho / rueda pulsada) arrastrando: desplazar.
 * - Toque corto (o clic): seleccionar el diente bajo el dedo.
 * - Doble toque o botón: volver a la vista inicial.
 */
@Composable
fun Odontogram3DView(
    onToothSelected: (Int) -> Unit,
    entries: List<OdontogramEntry>,
    modifier: Modifier = Modifier
) {
    val currentOnToothSelected by rememberUpdatedState(onToothSelected)

    val engine = rememberEngine()
    val modelLoader = rememberModelLoader(engine)
    val cameraNode = rememberCameraNode(engine)
    val cameraManipulator = remember { DentalCameraManipulator() }
    val mousePan = remember { MousePanHandler(cameraManipulator) }
    val cameraSmoother = remember { CameraSmoother() }
    var sceneView by remember { mutableStateOf<SceneView?>(null) }

    val modelNode = remember(modelLoader) {
        ModelNode(
            modelInstance = modelLoader.createModelInstance(MODEL_ASSET),
            scaleToUnits = 1f,
            centerOrigin = Position(0f, 0f, 0f)
        )
    }
    val childNodes = rememberNodes { add(modelNode) }

    val gestureListener = rememberOnGestureListener(
        onSingleTapConfirmed = { event, _ ->
            val view = sceneView ?: return@rememberOnGestureListener
            pickTooth(view, modelNode, event) { tooth -> currentOnToothSelected(tooth) }
        },
        onDoubleTap = { _, _ -> cameraManipulator.resetView() }
    )

    Box(modifier = modifier) {
        Scene(
            modifier = Modifier.fillMaxSize(),
            engine = engine,
            modelLoader = modelLoader,
            cameraNode = cameraNode,
            childNodes = childNodes,
            cameraManipulator = cameraManipulator,
            onGestureListener = gestureListener,
            // Arrastre con clic derecho o rueda pulsada = desplazar (solo ratón).
            onTouchEvent = { event, _ ->
                mousePan.onTouchEvent(event, sceneView?.height ?: 0)
            },
            // La cámara sigue al manipulador con suavizado: el giro, el zoom y el
            // desplazamiento se interpolan en cada fotograma en vez de ir a saltos.
            onFrame = { frameTimeNanos ->
                cameraSmoother.apply(frameTimeNanos, cameraManipulator, cameraNode)
            },
            onViewCreated = {
                sceneView = this
                // Rueda del ratón = zoom hacia el cursor.
                setOnGenericMotionListener { v, event ->
                    if (event.isFromSource(InputDevice.SOURCE_CLASS_POINTER) &&
                        event.actionMasked == MotionEvent.ACTION_SCROLL
                    ) {
                        val wheel = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
                        cameraManipulator.zoom(
                            x = event.x.toInt(),
                            y = v.height - event.y.toInt(),
                            delta = -wheel * WHEEL_ZOOM_FACTOR
                        )
                        true
                    } else {
                        false
                    }
                }
            }
        )

        Text(
            text = stringResource(R.string.odontogram_3d_hint),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
        )

        SmallFloatingActionButton(
            onClick = { cameraManipulator.resetView() },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(12.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.CenterFocusStrong,
                contentDescription = stringResource(R.string.odontogram_3d_reset)
            )
        }
    }
}

/**
 * Selección precisa por píxel: Filament devuelve la malla exacta bajo el dedo,
 * no una caja de colisión aproximada. Los nodos del GLB se llaman "Tooth_36_Occlusal",
 * "Tooth_11_Buccal", etc.; la encía ("Gingiva_*") se ignora.
 */
private fun pickTooth(
    sceneView: SceneView,
    modelNode: ModelNode,
    event: MotionEvent,
    onTooth: (Int) -> Unit
) {
    val x = event.x.toInt()
    val y = sceneView.height - event.y.toInt() // Filament cuenta Y desde abajo.
    sceneView.view.pick(x, y, Handler(Looper.getMainLooper())) { result ->
        val name = modelNode.model.getName(result.renderable) ?: return@pick
        TOOTH_NAME_REGEX.find(name)?.groupValues?.get(1)?.toIntOrNull()?.let(onTooth)
    }
}

/**
 * Manipulador de cámara nativo de Filament en modo ORBIT, con límites de zoom
 * y una vista inicial a la que se puede volver.
 */
private class DentalCameraManipulator : CameraGestureDetector.DefaultCameraManipulator(
    Manipulator.Builder()
        .orbitHomePosition(CAMERA_HOME.x, CAMERA_HOME.y, CAMERA_HOME.z)
        .targetPosition(CAMERA_TARGET.x, CAMERA_TARGET.y, CAMERA_TARGET.z)
        .orbitSpeed(ORBIT_SPEED, ORBIT_SPEED)
        .zoomSpeed(ZOOM_SPEED)
        .build(Manipulator.Mode.ORBIT)
) {
    private val eye = FloatArray(3)
    private val target = FloatArray(3)
    private val up = FloatArray(3)

    // Pellizco: delta negativo = acercar.
    override fun scrollUpdate(x: Int, y: Int, prevSeparation: Float, currSeparation: Float) {
        zoom(x, y, (prevSeparation - currSeparation) * PINCH_ZOOM_FACTOR)
    }

    /** Zoom hacia el punto (x, y) de la pantalla. delta < 0 acerca, delta > 0 aleja. */
    fun zoom(x: Int, y: Int, delta: Float) {
        if (delta == 0f) return
        val distance = distanceToModel()
        if (delta < 0f && distance <= MIN_CAMERA_DISTANCE) return
        if (delta > 0f && distance >= MAX_CAMERA_DISTANCE) return
        manipulator.scroll(x, y, delta)
        // Si el paso se ha pasado del límite, se deshace para no atravesar ni perder el modelo.
        val newDistance = distanceToModel()
        if (newDistance < MIN_CAMERA_DISTANCE * 0.9f || newDistance > MAX_CAMERA_DISTANCE * 1.1f) {
            manipulator.scroll(x, y, -delta)
        }
    }

    /** Lee la posición objetivo de la cámara (ojo, punto al que mira, vector arriba). */
    fun lookAt(eye: FloatArray, target: FloatArray, up: FloatArray) {
        manipulator.getLookAt(eye, target, up)
    }

    fun resetView() {
        manipulator.jumpToBookmark(manipulator.homeBookmark)
    }

    private fun distanceToModel(): Float {
        manipulator.getLookAt(eye, target, up)
        val dx = eye[0] - CAMERA_TARGET.x
        val dy = eye[1] - CAMERA_TARGET.y
        val dz = eye[2] - CAMERA_TARGET.z
        return sqrt(dx * dx + dy * dy + dz * dz)
    }
}

/**
 * Suaviza el movimiento de la cámara: en cada fotograma se acerca una fracción
 * a la posición que marca el manipulador (interpolación exponencial, independiente
 * de los FPS). Así el giro y el zoom se ven fluidos y frenan con suavidad al soltar.
 */
private class CameraSmoother {
    private val targetEye = FloatArray(3)
    private val targetCenter = FloatArray(3)
    private val targetUp = FloatArray(3)
    private val eye = FloatArray(3)
    private val center = FloatArray(3)
    private val up = FloatArray(3)
    private var lastFrameNanos = 0L

    fun apply(frameTimeNanos: Long, manipulator: DentalCameraManipulator, cameraNode: CameraNode) {
        manipulator.lookAt(targetEye, targetCenter, targetUp)
        if (lastFrameNanos == 0L) {
            targetEye.copyInto(eye); targetCenter.copyInto(center); targetUp.copyInto(up)
        } else {
            val dt = ((frameTimeNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0f, 0.1f)
            val alpha = 1f - exp(-CAMERA_SMOOTHING * dt)
            for (i in 0..2) {
                eye[i] += (targetEye[i] - eye[i]) * alpha
                center[i] += (targetCenter[i] - center[i]) * alpha
                up[i] += (targetUp[i] - up[i]) * alpha
            }
        }
        lastFrameNanos = frameTimeNanos
        cameraNode.worldPosition = Position(eye[0], eye[1], eye[2])
        cameraNode.lookAt(
            targetWorldPosition = Position(center[0], center[1], center[2]),
            upDirection = Direction(up[0], up[1], up[2]),
            smooth = false
        )
    }
}

/**
 * Con ratón: clic derecho o rueda pulsada + arrastrar desplaza la vista (pan).
 * El clic izquierdo no se toca: lo gestiona SceneView (girar y seleccionar).
 */
private class MousePanHandler(
    private val manipulator: CameraGestureDetector.CameraManipulator
) {
    private var panning = false

    fun onTouchEvent(event: MotionEvent, viewHeight: Int): Boolean {
        if (!event.isFromSource(InputDevice.SOURCE_MOUSE)) return false
        val x = event.x.toInt()
        val y = viewHeight - event.y.toInt()
        val panButtons = MotionEvent.BUTTON_SECONDARY or MotionEvent.BUTTON_TERTIARY
        return when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (event.buttonState and panButtons != 0) {
                    panning = true
                    manipulator.grabBegin(x, y, true)
                    true
                } else {
                    false
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (panning) manipulator.grabUpdate(x, y)
                panning
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val wasPanning = panning
                if (panning) manipulator.grabEnd()
                panning = false
                wasPanning
            }
            else -> panning
        }
    }
}
