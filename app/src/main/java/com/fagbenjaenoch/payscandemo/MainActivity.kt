package com.fagbenjaenoch.payscandemo

import android.Manifest
import android.app.Activity
import android.graphics.Bitmap
import android.content.ClipData
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.util.Size
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.camera.core.ZoomState
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration.Companion.milliseconds

// ---------------------------------------------------------------------------
// Tuning constants
// ---------------------------------------------------------------------------

/** Clear live results if no text has been seen for this long. */
private const val STALE_TEXT_MS = 1_500L

/**
 * The writing zone, as fractions of the preview box. The analyzer and the overlay both use it.
 * Tall enough for the bank name, the account name and the account number stacked in any order.
 */
private const val BAND_LEFT = 0.05f
private const val BAND_RIGHT = 0.95f
private const val BAND_TOP = 0.18f
private const val BAND_BOTTOM = 0.82f

/** Target analysis resolution. Higher than CameraX's 640x480 default so small print is readable. */
private val ANALYSIS_SIZE = Size(1280, 720)

/** Capture mode: the still photo is taken near this size (about 3.7 MP: sharp enough, light enough). */
private val STILL_SIZE = Size(2560, 1440)

/** The scanning sweep is shown at least this long so a fast result does not flash by. */
private const val MIN_SCAN_ANIMATION_MS = 700L

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    setContent {
      MaterialTheme {
        CameraFlashlightApp()
      }
    }
  }
}

// ---------------------------------------------------------------------------
// Permission handling
// ---------------------------------------------------------------------------

private fun Context.findActivity(): Activity? {
  var ctx = this
  while (ctx is ContextWrapper) {
    if (ctx is Activity) return ctx
    ctx = ctx.baseContext
  }
  return null
}

@Composable
fun CameraFlashlightApp() {
  val context = LocalContext.current
  val activity = remember(context) { context.findActivity() }

  fun isGranted() = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
      PackageManager.PERMISSION_GRANTED

  var hasCameraPermission by remember { mutableStateOf(isGranted()) }
  var permanentlyDenied by remember { mutableStateOf(false) }
  var askedOnce by rememberSaveable { mutableStateOf(false) }

  val permissionLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.RequestPermission()
  ) { granted ->
    hasCameraPermission = granted
    permanentlyDenied = !granted && activity != null &&
        !ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.CAMERA)
  }

  LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
    hasCameraPermission = isGranted()
    if (hasCameraPermission) permanentlyDenied = false
  }

  LaunchedEffect(Unit) {
    if (!hasCameraPermission && !askedOnce) {
      askedOnce = true
      permissionLauncher.launch(Manifest.permission.CAMERA)
    }
  }

  if (hasCameraPermission) {
    CameraWithTorchAndOcrScreen()
  } else {
    Column(
      modifier = Modifier
        .fillMaxSize()
        .padding(24.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.Center
    ) {
      Text(
        text = if (permanentlyDenied) {
          "Camera access is turned off. Enable it in Settings to scan text."
        } else {
          "Camera access is needed to scan text."
        },
        textAlign = TextAlign.Center,
        style = MaterialTheme.typography.bodyLarge
      )
      Spacer(Modifier.height(16.dp))
      if (permanentlyDenied) {
        Button(onClick = {
          context.startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
              data = Uri.fromParts("package", context.packageName, null)
            }
          )
        }) { Text("Open Settings") }
      } else {
        Button(onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) }) {
          Text("Grant Camera Permission")
        }
      }
    }
  }
}

// ---------------------------------------------------------------------------
// OCR analyzer (delegates NUBAN filtering to NubanFilter on workerExecutor)
// ---------------------------------------------------------------------------

/** One recognized text block. [box] is in preview-view pixels, or null if it couldn't be mapped. */
data class OcrBlock(
  val text: String,
  val box: Rect?,
  val matchesNuban: Boolean = false
)

/** Combined frame output containing raw OCR blocks and any confirmed NUBAN candidate. */
data class OcrScanResult(
  val blocks: List<OcrBlock>,
  val nuban: NubanCandidate?
)

class OcrAnalyzer(
  private val recognizer: TextRecognizer,
  private val nubanFilter: NubanFilter,
  private val workerExecutor: Executor,
  private val appContext: Context,
  private val isPaused: () -> Boolean,
  private val isLocked: () -> Boolean,
  private val isHandwriting: () -> Boolean,
  private val viewSize: () -> IntSize,
  private val onHandwritingUnavailable: (String) -> Unit,
  private val onResult: (OcrScanResult) -> Unit
) : ImageAnalysis.Analyzer {

  private val released = AtomicBoolean(false)
  private val throttle = AnalysisThrottle()

  // Handwriting pipeline (PaddleOCR PP-OCRv6_tiny via ONNX Runtime). Analyzer thread only.
  private var paddleOcr: PaddleOcrEngine? = null
  private val handwritingFilter = HandwritingNubanFilter()
  private var wasHandwriting = false
  private var modelFailed = false

  /** Call before closing the recognizer so late frames/results are ignored safely. */
  fun release() = released.set(true)

  /** Clears handwriting frame-voting history (call alongside nubanFilter.reset()). */
  fun resetHandwriting() = handwritingFilter.reset()

  /** Run this on the analyzer executor, after [release], so it cannot overlap a frame. */
  fun closeModel() {
    paddleOcr?.close()
    paddleOcr = null
  }

  @OptIn(ExperimentalGetImage::class)
  override fun analyze(imageProxy: ImageProxy) {
    val now = SystemClock.elapsedRealtime()
    val mediaImage = imageProxy.image
    val handwriting = isHandwriting()
    val minInterval = AnalysisPolicy.minInterval(handwriting, isLocked())

    // Throttle, pause and shutdown checks. Always close the proxy or the stream freezes.
    if (released.get() || isPaused() || mediaImage == null ||
      !throttle.tryAcquire(now, minInterval)
    ) {
      imageProxy.close()
      return
    }

    if (handwriting != wasHandwriting) {      // mode just changed: start both pipelines fresh
      wasHandwriting = handwriting
      handwritingFilter.reset()
      nubanFilter.reset()
      modelFailed = false
    }
    if (handwriting) {
      analyzeHandwriting(imageProxy)
      return
    }

    val rotation = imageProxy.imageInfo.rotationDegrees
    val upright = rotation % 180 == 0
    val imageW = if (upright) imageProxy.width else imageProxy.height
    val imageH = if (upright) imageProxy.height else imageProxy.width
    val image = InputImage.fromMediaImage(mediaImage, rotation)

    try {
      recognizer.process(image)
        .addOnSuccessListener(workerExecutor) { visionText ->
          if (released.get()) return@addOnSuccessListener
          val size = viewSize()
          val confirmedNuban = nubanFilter.filter(visionText.text)

          val textBlocks = visionText.textBlocks
          val blocks = ArrayList<OcrBlock>(textBlocks.size)
          for (i in 0 until textBlocks.size) {
            val block = textBlocks[i]
            val text = block.text
            if (text.isNotBlank()) {
              val trimmed = text.trim()
              val box = block.boundingBox?.let { mapToView(it, imageW, imageH, size) }
              val matchesNuban = confirmedNuban != null &&
                  nubanFilter.matchesBlock(trimmed, confirmedNuban)
              blocks.add(OcrBlock(trimmed, box, matchesNuban))
            }
          }

          if (blocks.isNotEmpty() || confirmedNuban != null) {
            onResult(OcrScanResult(blocks, confirmedNuban))
          }
        }
        .addOnCompleteListener { imageProxy.close() }
    } catch (_: Exception) {
      // Recognizer already closed or similar: never leak the frame.
      imageProxy.close()
    }
  }

  /** Handwriting path: YUV ROI inside dashed band -> PaddleOCR det+rec -> fuzzy bank + NUBAN filter. */
  private fun analyzeHandwriting(imageProxy: ImageProxy) {
    try {
      if (modelFailed) return
      val size = viewSize()
      if (size.width == 0 || size.height == 0) return

      val engine = ensurePaddle() ?: return
      val roi = PaddleRoi(
        size.width * BAND_LEFT, size.height * BAND_TOP,
        size.width * BAND_RIGHT, size.height * BAND_BOTTOM
      )
      val output = engine.recognizeFrame(imageProxy, size.width, size.height, roi)
      if (released.get()) return

      Log.d(
        "PaddleBench",
        "live det=${output.detMs}ms rec=${output.recMs}ms total=${output.totalMs}ms " +
            "lines=${output.lines.size} " +
            output.lines.joinToString(" | ") { "${it.rawText}->${it.text}(${it.decodedMode})" }
      )

      val confirmedNuban = handwritingFilter.filter(output.lines)
      val blocks = output.lines.map { line ->
        val rect = Rect(line.box.left, line.box.top, line.box.right, line.box.bottom)
        val matches = confirmedNuban != null &&
            NubanExtractor.containsNumber(line.text, confirmedNuban.number)
        OcrBlock(line.text, rect, matches)
      }

      if (blocks.isNotEmpty() || confirmedNuban != null) {
        onResult(OcrScanResult(blocks, confirmedNuban))
      }
    } catch (_: Exception) {
      // A bad frame must never crash the analyzer.
    } finally {
      imageProxy.close()
    }
  }

  /** PaddleOCR engine, created on first use. Analyzer thread only. Null (and user told) if it cannot load. */
  private fun ensurePaddle(): PaddleOcrEngine? {
    paddleOcr?.let { return it }
    if (modelFailed) return null
    return try {
      PaddleOcrEngine(appContext).also { paddleOcr = it }
    } catch (e: Throwable) {
      modelFailed = true
      onHandwritingUnavailable("PaddleOCR model could not be loaded: ${e.message}")
      null
    }
  }

  /**
   * Capture mode, step 1: take the photo. The result is an upright bitmap that shows exactly what the preview
   * box showed ([onBitmap] gets null if the capture failed). Runs on the analyzer thread, never the main thread.
   */
  fun capture(imageCapture: ImageCapture, onBitmap: (Bitmap?) -> Unit) {
    imageCapture.takePicture(workerExecutor, object : ImageCapture.OnImageCapturedCallback() {
      override fun onCaptureSuccess(image: ImageProxy) {
        val size = viewSize()
        val bitmap = try { image.toViewBitmap(size.width, size.height) } catch (_: Throwable) { null }
        onBitmap(bitmap)
      }

      override fun onError(exception: ImageCaptureException) = onBitmap(null)
    })
  }

  /**
   * Capture mode, step 2: read the photo in the chosen mode. Runs on the analyzer thread (the LiteRT model must
   * stay on one thread). [onDone] gets null when nothing could be read at all.
   */
  fun scanStill(bitmap: Bitmap, handwriting: Boolean, onDone: (OcrScanResult?) -> Unit) {
    workerExecutor.execute {
      if (released.get()) { onDone(null); return@execute }
      try {
        if (handwriting) onDone(handwritingStill(bitmap)) else printedStill(bitmap, onDone)
      } catch (_: Throwable) {
        onDone(null)
      }
    }
  }

  private fun handwritingStill(bitmap: Bitmap): OcrScanResult? {
    val engine = ensurePaddle() ?: return null
    val roi = PaddleRoi(
      bitmap.width * BAND_LEFT,
      bitmap.height * BAND_TOP,
      bitmap.width * BAND_RIGHT,
      bitmap.height * BAND_BOTTOM
    )
    var output = engine.recognizeBitmap(bitmap, roi)
    if (output.lines.isEmpty()) {
      output = engine.recognizeBitmap(bitmap, null)
    }
    val size = viewSize()
    val nuban = handwritingFilter.pickStill(output.lines)

    Log.d(
      "PaddleBench",
      "still det=${output.detMs}ms rec=${output.recMs}ms total=${output.totalMs}ms " +
          "lines=${output.lines.size} " +
          output.lines.joinToString(" | ") { "${it.rawText}->${it.text}(${it.decodedMode})" }
    )

    val blocks = output.lines.map { line ->
      val rect = mapToView(
        android.graphics.Rect(
          line.box.left.toInt(),
          line.box.top.toInt(),
          line.box.right.toInt(),
          line.box.bottom.toInt(),
        ),
        bitmap.width, bitmap.height, size
      )
      OcrBlock(
        line.text,
        rect,
        nuban != null && NubanExtractor.containsNumber(line.text, nuban.number)
      )
    }
    return OcrScanResult(blocks, nuban)
  }


  private fun printedStill(bitmap: Bitmap, onDone: (OcrScanResult?) -> Unit) {
    recognizer.process(InputImage.fromBitmap(bitmap, 0))
      .addOnSuccessListener(workerExecutor) { visionText ->
        val size = viewSize()
        val nuban = StillPrinted.pick(visionText.text.lines())
        val blocks = ArrayList<OcrBlock>()
        for (block in visionText.textBlocks) {
          val text = block.text.trim()
          if (text.isEmpty()) continue
          val box = block.boundingBox?.let { mapToView(it, bitmap.width, bitmap.height, size) }
          blocks.add(OcrBlock(text, box, nuban != null && NubanExtractor.containsNumber(text, nuban.number)))
        }
        onDone(OcrScanResult(blocks, nuban))
      }
      .addOnFailureListener(workerExecutor) { onDone(null) }
  }

  /** Maps image coordinates to PreviewView coordinates (FILL_CENTER, same aspect ratio on both use cases). */
  private fun mapToView(box: android.graphics.Rect, imageW: Int, imageH: Int, view: IntSize): Rect? {
    val b = ViewMapping.imageToView(
      box.left, box.top, box.right, box.bottom, imageW, imageH, view.width, view.height
    ) ?: return null
    return Rect(left = b.left, top = b.top, right = b.right, bottom = b.bottom)
  }
}

// ---------------------------------------------------------------------------
// Camera use case builders
// ---------------------------------------------------------------------------

private val aspectStrategy = AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY

private fun buildPreview(previewView: PreviewView): Preview =
  Preview.Builder()
    .setResolutionSelector(
      ResolutionSelector.Builder().setAspectRatioStrategy(aspectStrategy).build()
    )
    .build()
    .also { it.surfaceProvider = previewView.surfaceProvider }

private fun buildImageAnalysis(): ImageAnalysis =
  ImageAnalysis.Builder()
    .setResolutionSelector(
      ResolutionSelector.Builder()
        .setAspectRatioStrategy(aspectStrategy)
        .setResolutionStrategy(
          ResolutionStrategy(
            ANALYSIS_SIZE,
            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
          )
        )
        .build()
    )
    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
    .build()
private fun buildImageCapture(): ImageCapture =
  ImageCapture.Builder()
    .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
    .setResolutionSelector(
      ResolutionSelector.Builder()
        .setAspectRatioStrategy(aspectStrategy)
        .setResolutionStrategy(
          ResolutionStrategy(
            STILL_SIZE,
            ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER
          )
        )
        .build()
    )
    .build()

// ---------------------------------------------------------------------------
// Main screen
// ---------------------------------------------------------------------------

@Composable
fun CameraWithTorchAndOcrScreen() {
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current
  val clipboard = LocalClipboard.current
  val scope = rememberCoroutineScope()

  val nubanFilter = remember { NubanFilter() }
  var camera by remember { mutableStateOf<Camera?>(null) }
  var isTorchOn by rememberSaveable { mutableStateOf(false) }
  var zoomRatio by rememberSaveable { mutableFloatStateOf(1f) }
  var minZoomRatio by remember { mutableFloatStateOf(1f) }
  var maxZoomRatio by remember { mutableFloatStateOf(1f) }
  var blocks by remember { mutableStateOf<List<OcrBlock>>(emptyList()) }
  var detectedNuban by remember { mutableStateOf<NubanCandidate?>(null) }
  var lastTextAt by remember { mutableLongStateOf(0L) }
  // Capture mode: a still photo is taken, then read in either mode (the mode can be switched afterwards).
  var captureMode by rememberSaveable { mutableStateOf(false) }
  var captured by remember { mutableStateOf<Bitmap?>(null) }
  var scanning by remember { mutableStateOf(false) }
  var noResult by remember { mutableStateOf(false) }
  val stillResults = remember { HashMap<Boolean, OcrScanResult?>() }   // handwriting? -> result, so switching back is instant
  var analyzerRef by remember { mutableStateOf<OcrAnalyzer?>(null) }
  var imageCaptureRef by remember { mutableStateOf<ImageCapture?>(null) }
  var selectedIndex by remember { mutableStateOf<Int?>(null) }
  var previewSize by remember { mutableStateOf(IntSize.Zero) }
  var handwritingMode by rememberSaveable { mutableStateOf(false) }

  val previewView = remember {
    PreviewView(context).apply {
      implementationMode = PreviewView.ImplementationMode.PERFORMANCE
      scaleType = PreviewView.ScaleType.FILL_CENTER
    }
  }

  DisposableEffect(lifecycleOwner) {
    val executor = Executors.newSingleThreadExecutor()
    val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    val analyzer = OcrAnalyzer(
      recognizer = recognizer,
      nubanFilter = nubanFilter,
      workerExecutor = executor,
      appContext = context.applicationContext,
      isPaused = { captureMode },
      isLocked = { detectedNuban?.confidence == Confidence.HIGH },
      isHandwriting = { handwritingMode },
      viewSize = { previewSize },
      onHandwritingUnavailable = { message ->
        ContextCompat.getMainExecutor(context).execute {
          handwritingMode = false
          detectedNuban = null
          Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        }
      },
      onResult = { result ->
        if (!captureMode) {
          if (result.blocks.isNotEmpty()) {
            blocks = result.blocks
            lastTextAt = SystemClock.elapsedRealtime()
          }
          if (result.nuban != null) {
            detectedNuban = result.nuban
            lastTextAt = SystemClock.elapsedRealtime()
          }
        }
      }
    )
    val imageAnalysis = buildImageAnalysis().also { it.setAnalyzer(executor, analyzer) }
    val imageCapture = buildImageCapture()
    analyzerRef = analyzer
    imageCaptureRef = imageCapture

    val providerFuture = ProcessCameraProvider.getInstance(context)
    var provider: ProcessCameraProvider? = null
    var disposed = false

    providerFuture.addListener({
      if (disposed) return@addListener
      val p = providerFuture.get()
      provider = p
      p.unbindAll()
      camera = p.bindToLifecycle(
        lifecycleOwner,
        CameraSelector.DEFAULT_BACK_CAMERA,
        buildPreview(previewView),
        imageAnalysis,
        imageCapture
      )
    }, ContextCompat.getMainExecutor(context))

    onDispose {
      disposed = true
      analyzerRef = null
      imageCaptureRef = null
      analyzer.release()
      imageAnalysis.clearAnalyzer()
      provider?.unbindAll()
      executor.execute { analyzer.closeModel() }   // queued behind any running frame
      executor.shutdown()
      recognizer.close()
      camera = null
    }
  }

  DisposableEffect(camera, lifecycleOwner) {
    val cam = camera
    val observer = Observer<ZoomState> { state ->
      minZoomRatio = state.minZoomRatio
      maxZoomRatio = state.maxZoomRatio
      zoomRatio = zoomRatio.coerceIn(minZoomRatio, maxZoomRatio)
    }
    cam?.cameraInfo?.zoomState?.observe(lifecycleOwner, observer)

    onDispose {
      cam?.cameraInfo?.zoomState?.removeObserver(observer)
    }
  }

  // Torch: re-applied whenever the camera rebinds or the saved state changes.
  LaunchedEffect(camera, isTorchOn) {
    camera?.takeIf { it.cameraInfo.hasFlashUnit() }
      ?.cameraControl?.enableTorch(isTorchOn)
  }

  // Re-apply zoom ratio on camera rebind or zoomRatio change
  LaunchedEffect(camera, zoomRatio, minZoomRatio, maxZoomRatio) {
    camera?.cameraControl?.setZoomRatio(zoomRatio.coerceIn(minZoomRatio, maxZoomRatio))
  }

  // Clear stale text and NUBAN votes after the camera points away.
  LaunchedEffect(Unit) {
    while (true) {
      delay(500.milliseconds)
      if (!captureMode && (blocks.isNotEmpty() || detectedNuban != null) &&
        SystemClock.elapsedRealtime() - lastTextAt > STALE_TEXT_MS
      ) {
        blocks = emptyList()
        detectedNuban = null
        nubanFilter.reset()
        analyzerRef?.resetHandwriting()
      }
    }
  }

  fun showStill(result: OcrScanResult?) {
    blocks = result?.blocks ?: emptyList()
    detectedNuban = result?.nuban
    noResult = result?.nuban == null
  }

  /** Reads the captured photo in the chosen mode, keeping the sweep on screen for a minimum time. */
  fun scanCaptured(bitmap: Bitmap, handwriting: Boolean) {
    val analyzer = analyzerRef ?: return
    val started = SystemClock.elapsedRealtime()
    scanning = true
    noResult = false
    selectedIndex = null
    analyzer.scanStill(bitmap, handwriting) { result ->
      val wait = (MIN_SCAN_ANIMATION_MS - (SystemClock.elapsedRealtime() - started)).coerceAtLeast(0L)
      scope.launch {
        delay(wait.milliseconds)
        if (captured === bitmap) {            // the user may have retaken or left capture mode meanwhile
          stillResults[handwriting] = result
          showStill(result)
          scanning = false
        }
      }
    }
  }

  fun clearStill() {
    captured = null
    scanning = false
    noResult = false
    selectedIndex = null
    blocks = emptyList()
    detectedNuban = null
    stillResults.clear()
  }

  fun takePhoto() {
    val analyzer = analyzerRef ?: return
    val ic = imageCaptureRef ?: return
    if (scanning || captured != null) return
    scanning = true
    noResult = false
    analyzer.capture(ic) { bitmap ->
      if (bitmap == null) {
        ContextCompat.getMainExecutor(context).execute {
          scanning = false
          Toast.makeText(context, "Could not take the photo. Try again.", Toast.LENGTH_SHORT).show()
        }
      } else {
        captured = bitmap
        scanCaptured(bitmap, handwritingMode)
      }
    }
  }

  fun selectCaptureMode(on: Boolean) {
    if (on == captureMode) return
    captureMode = on
    clearStill()
    nubanFilter.reset()
    analyzerRef?.resetHandwriting()
  }

  fun toggleHandwriting() {
    handwritingMode = !handwritingMode
    selectedIndex = null
    nubanFilter.reset()
    analyzerRef?.resetHandwriting()
    val still = captured
    if (captureMode && still != null) {
      // Same photo, other reader: use the earlier result if there is one, otherwise scan again.
      if (stillResults.containsKey(handwritingMode)) showStill(stillResults[handwritingMode])
      else { blocks = emptyList(); detectedNuban = null; scanCaptured(still, handwritingMode) }
    } else {
      blocks = emptyList()
      detectedNuban = null
    }
  }

  fun copyText(label: String, text: String) {
    scope.launch {
      clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(label, text)))
      if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.S_V2) {
        Toast.makeText(context, "Copied to clipboard", Toast.LENGTH_SHORT).show()
      }
    }
  }

  val selectedBlock = selectedIndex?.let { blocks.getOrNull(it) }
  val displayText = remember(selectedBlock, blocks) {
    selectedBlock?.text ?: blocks.joinToString("\n") { it.text }
  }
  val hasFlash = camera?.cameraInfo?.hasFlashUnit() == true

  Box(
    modifier = Modifier
      .fillMaxSize()
      .background(Color.Black)
      .then(
        if (captured == null) {
          Modifier.pointerInput(camera, minZoomRatio, maxZoomRatio) {
            detectTransformGestures { _, _, zoomChange, _ ->
              if (captured == null) {
                zoomRatio = (zoomRatio * zoomChange).coerceIn(minZoomRatio, maxZoomRatio)
              }
            }
          }
        } else {
          Modifier
        }
      )
  ) {
    // Centered 4:3 Camera Feed Container (Restricted to middle portion of screen)
    Box(
      modifier = Modifier
        .align(Alignment.Center)
        .aspectRatio(4f / 3f)
        .clip(RoundedCornerShape(16.dp))
        .background(Color.DarkGray)
        .onSizeChanged { previewSize = it }
    ) {
      AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { previewView }
      )

      // The captured photo covers the camera feed (it was cut to the same shape as this box).
      val stillImage = remember(captured) { captured?.asImageBitmap() }
      stillImage?.let { frame ->
        Image(
          bitmap = frame,
          contentDescription = null,
          contentScale = ContentScale.Crop,
          modifier = Modifier.fillMaxSize()
        )
      }

      // Viewfinder Scanner Guide Overlay
      if (captureMode) {
        if (captured == null && !scanning) {
          ViewfinderOverlay()
          Text(
            text = "Frame the account details, then tap the shutter",
            color = Color.White,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier
              .align(Alignment.BottomCenter)
              .padding(bottom = 12.dp)
          )
        }
      } else if (handwritingMode) {
        HandwritingBandOverlay()
        if (detectedNuban == null) {
          Text(
            text = "Write the bank name and account number inside the box",
            color = Color.White,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier
              .align(Alignment.BottomCenter)
              .padding(bottom = 12.dp)
          )
        }
      } else {
        ViewfinderOverlay()
      }

      if (scanning && captured != null) ScanningSweep()
      if (noResult && !scanning) {
        Text(
          text = if (handwritingMode) "No account number found. Try printed mode or retake."
                 else "No account number found. Try handwriting mode or retake.",
          color = Color.White,
          style = MaterialTheme.typography.labelLarge,
          modifier = Modifier
            .align(Alignment.BottomCenter)
            .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 6.dp)
        )
      }

      // Single-pass Canvas for bounding boxes inside the 4:3 viewport
      Canvas(
        modifier = Modifier
          .fillMaxSize()
          .then(
            if (captured != null && !scanning) {
              Modifier.pointerInput(blocks) {
                detectTapGestures { tapOffset ->
                  val hit = blocks.indexOfLast { it.box?.contains(tapOffset) == true }
                  selectedIndex = when {
                    hit == -1 || hit == selectedIndex -> null
                    else -> hit
                  }
                }
              }
            } else {
              Modifier
            }
          )
      ) {
        val selectedStroke = 3.dp.toPx()
        val defaultStroke = 1.5.dp.toPx()
        val defaultColor = Color.White.copy(alpha = 0.8f)
        val nubanColor = Color(0xFF00E676)

        blocks.forEachIndexed { index, block ->
          val r = block.box ?: return@forEachIndexed
          val selected = index == selectedIndex
          val color = when {
            selected -> Color.Yellow
            block.matchesNuban -> nubanColor
            else -> defaultColor
          }
          drawRect(
            color = color,
            topLeft = r.topLeft,
            size = r.size,
            style = Stroke(
              width = if (selected || block.matchesNuban) selectedStroke else defaultStroke
            )
          )
        }
      }
    }

    // Top Floating Bar (Flash, Live/Capture, Printed/Handwriting, Zoom, Copy)
    Box(
      modifier = Modifier
        .align(Alignment.TopCenter)
        .statusBarsPadding()
        .padding(top = 16.dp)
    ) {
      TopFloatingBar(
        isTorchOn = isTorchOn,
        hasFlash = hasFlash,
        captureMode = captureMode,
        locked = scanning,
        isHandwriting = handwritingMode,
        zoomRatio = zoomRatio,
        maxZoomRatio = maxZoomRatio,
        onToggleHandwriting = { toggleHandwriting() },
        onToggleFlash = { isTorchOn = !isTorchOn },
        onSelectCapture = { selectCaptureMode(it) },
        onToggleZoom = {
          zoomRatio = if (zoomRatio < 1.8f) {
            2f.coerceAtMost(maxZoomRatio)
          } else {
            1f
          }
        },
        onCopyAll = { copyText("Recognized text", displayText) },
        hasText = displayText.isNotEmpty()
      )
    }

    // Capture mode: shutter at the bottom (retake once a photo exists)
    if (captureMode) {
      Box(
        modifier = Modifier
          .align(Alignment.BottomCenter)
          .navigationBarsPadding()
          .padding(bottom = 20.dp)
      ) {
        ShutterButton(
          hasPhoto = captured != null,
          busy = scanning,
          onClick = { if (captured != null) clearStill() else takePhoto() }
        )
      }
    }

    // Bottom overlay: Bank details card displayed ONLY when an account number has been identified
    detectedNuban?.let { candidate ->
      Box(
        modifier = Modifier
          .align(Alignment.BottomCenter)
          .fillMaxWidth()
          .navigationBarsPadding()
          .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = if (captureMode) 112.dp else 20.dp)
      ) {
        NubanResultCard(
          candidate = candidate,
          onCopyAccount = { copyText("NUBAN account number", it) },
          onVerify = { accountNum ->
            Toast.makeText(context, "Verifying $accountNum...", Toast.LENGTH_SHORT).show()
          }
        )
      }
    }
  }
}

@Composable
private fun TopFloatingBar(
  isTorchOn: Boolean,
  hasFlash: Boolean,
  captureMode: Boolean,
  locked: Boolean,
  isHandwriting: Boolean,
  zoomRatio: Float,
  maxZoomRatio: Float,
  onToggleHandwriting: () -> Unit,
  onToggleFlash: () -> Unit,
  onSelectCapture: (Boolean) -> Unit,
  onToggleZoom: () -> Unit,
  onCopyAll: () -> Unit,
  hasText: Boolean
) {
  Surface(
    color = Color(0xFF1E1E22).copy(alpha = 0.95f),
    shape = RoundedCornerShape(50.dp),
    tonalElevation = 8.dp,
    modifier = Modifier.wrapContentSize()
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      // 1. Flash Icon Button (Lightning bolt)
      if (hasFlash) {
        IconButton(onClick = onToggleFlash) {
          Icon(
            imageVector = if (isTorchOn) Icons.Filled.FlashOn else Icons.Filled.FlashOff,
            contentDescription = "Flash",
            tint = if (isTorchOn) Color(0xFFFFD600) else Color.White
          )
        }
      }

      // 2. Live / Capture mode (two icons, the active one is highlighted)
      Surface(shape = RoundedCornerShape(50.dp), color = Color(0xFF333338)) {
        Row(modifier = Modifier.padding(3.dp)) {
          ModeIcon(Icons.Filled.Videocam, "Live mode", selected = !captureMode, enabled = !locked) { onSelectCapture(false) }
          ModeIcon(Icons.Filled.PhotoCamera, "Capture mode", selected = captureMode, enabled = !locked) { onSelectCapture(true) }
        }
      }

      // 2b. Printed / handwriting mode (Icons)
      Surface(
        onClick = onToggleHandwriting,
        enabled = !locked,
        shape = RoundedCornerShape(50.dp),
        color = if (isHandwriting) Color(0xFF007AFF) else Color(0xFF333338)
      ) {
        Box(
          modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
          contentAlignment = Alignment.Center
        ) {
          Icon(
            imageVector = if (isHandwriting) Icons.Filled.Edit else Icons.Filled.TextFields,
            contentDescription = if (isHandwriting) "Handwriting mode" else "Printed text mode",
            tint = Color.White,
            modifier = Modifier.size(20.dp)
          )
        }
      }

      // 3. Zoom Pill Button (1.0x)
      if (maxZoomRatio > 1f) {
        Surface(
          onClick = onToggleZoom,
          enabled = !captureMode,
          shape = RoundedCornerShape(50.dp),
          color = Color(0xFF333338)
        ) {
          Box(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
            contentAlignment = Alignment.Center
          ) {
            Text(
              text = String.format(Locale.US, "%.1fx", zoomRatio),
              style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
              color = Color.White
            )
          }
        }
      }

      // 4. Copy Icon Button (Overlapping pages / ContentCopy)
      IconButton(
        enabled = hasText,
        onClick = onCopyAll
      ) {
        Icon(
          imageVector = Icons.Filled.ContentCopy,
          contentDescription = "Copy All Text",
          tint = if (hasText) Color.White else Color(0xFF71717A)
        )
      }
    }
  }
}

@Composable
private fun ModeIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
  Surface(
    onClick = onClick,
    enabled = enabled,
    shape = RoundedCornerShape(50.dp),
    color = if (selected) Color.White else Color.Transparent
  ) {
    Icon(
      imageVector = icon,
      contentDescription = label,
      tint = if (selected) Color.Black else Color.White,
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp).size(20.dp)
    )
  }
}

/** Camera-style shutter; shows a retake arrow once a photo has been taken. */
@Composable
private fun ShutterButton(hasPhoto: Boolean, busy: Boolean, onClick: () -> Unit) {
  Surface(
    onClick = onClick,
    enabled = !busy,
    shape = CircleShape,
    color = Color.Transparent,
    border = BorderStroke(4.dp, Color.White),
    modifier = Modifier.size(72.dp)
  ) {
    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(6.dp)) {
      Surface(
        shape = CircleShape,
        color = if (busy) Color(0xFF9E9E9E) else Color.White,
        modifier = Modifier.fillMaxSize()
      ) {
        if (hasPhoto) {
          Box(contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.Refresh, contentDescription = "Retake", tint = Color.Black, modifier = Modifier.size(28.dp))
          }
        }
      }
    }
  }
}

/** Subtle scanning sweep: a soft horizontal band moving up and down the photo while it is being read. */
@Composable
private fun ScanningSweep() {
  val progress by rememberInfiniteTransition(label = "sweep").animateFloat(
    initialValue = 0f,
    targetValue = 1f,
    animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing), RepeatMode.Reverse),
    label = "sweepY"
  )
  Canvas(modifier = Modifier.fillMaxSize()) {
    drawRect(Color.Black.copy(alpha = 0.18f))
    val bandH = size.height * 0.16f
    val y = (size.height - bandH) * progress
    drawRect(
      brush = Brush.verticalGradient(
        listOf(Color.Transparent, Color(0xFF00E5FF).copy(alpha = 0.55f), Color.Transparent),
        startY = y, endY = y + bandH
      ),
      topLeft = androidx.compose.ui.geometry.Offset(0f, y),
      size = androidx.compose.ui.geometry.Size(size.width, bandH)
    )
  }
}

@Composable
private fun ViewfinderOverlay() {
  Canvas(modifier = Modifier.fillMaxSize()) {
    val width = size.width
    val height = size.height
    val boxWidth = width * 0.9f
    val boxHeight = height * 0.85f
    val left = (width - boxWidth) / 2f
    val top = (height - boxHeight) / 2f
    val right = left + boxWidth
    val bottom = top + boxHeight
    val cornerLength = 28.dp.toPx()
    val strokeWidth = 3.5.dp.toPx()
    val color = Color.White.copy(alpha = 0.85f)

    // Top-Left corner
    drawLine(color, androidx.compose.ui.geometry.Offset(left, top), androidx.compose.ui.geometry.Offset(left + cornerLength, top), strokeWidth)
    drawLine(color, androidx.compose.ui.geometry.Offset(left, top), androidx.compose.ui.geometry.Offset(left, top + cornerLength), strokeWidth)

    // Top-Right corner
    drawLine(color, androidx.compose.ui.geometry.Offset(right, top), androidx.compose.ui.geometry.Offset(right - cornerLength, top), strokeWidth)
    drawLine(color, androidx.compose.ui.geometry.Offset(right, top), androidx.compose.ui.geometry.Offset(right, top + cornerLength), strokeWidth)

    // Bottom-Left corner
    drawLine(color, androidx.compose.ui.geometry.Offset(left, bottom), androidx.compose.ui.geometry.Offset(left + cornerLength, bottom), strokeWidth)
    drawLine(color, androidx.compose.ui.geometry.Offset(left, bottom), androidx.compose.ui.geometry.Offset(left, bottom - cornerLength), strokeWidth)

    // Bottom-Right corner
    drawLine(color, androidx.compose.ui.geometry.Offset(right, bottom), androidx.compose.ui.geometry.Offset(right - cornerLength, bottom), strokeWidth)
    drawLine(color, androidx.compose.ui.geometry.Offset(right, bottom), androidx.compose.ui.geometry.Offset(right, bottom - cornerLength), strokeWidth)
  }
}

/** The zone where handwriting is read (dashed): same fractions the analyzer cuts out of the frame. */
@Composable
private fun HandwritingBandOverlay() {
  Canvas(modifier = Modifier.fillMaxSize()) {
    val left = size.width * BAND_LEFT
    val right = size.width * BAND_RIGHT
    val top = size.height * BAND_TOP
    val bottom = size.height * BAND_BOTTOM
    drawRect(
      color = Color.White.copy(alpha = 0.9f),
      topLeft = androidx.compose.ui.geometry.Offset(left, top),
      size = androidx.compose.ui.geometry.Size(right - left, bottom - top),
      style = Stroke(
        width = 3.dp.toPx(),
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(14.dp.toPx(), 9.dp.toPx()))
      )
    )
  }
}

@Composable
private fun NubanResultCard(
  candidate: NubanCandidate,
  onCopyAccount: (String) -> Unit,
  onVerify: (String) -> Unit
) {
  Surface(
    color = Color(0xFF1C1C1E),
    shape = RoundedCornerShape(32.dp),
    tonalElevation = 12.dp,
    modifier = Modifier.fillMaxWidth()
  ) {
    Column(
      modifier = Modifier.padding(22.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
      // 1. Header Row: Status Circle Dot + "BANK DETECTED •" + MoreVert Icon
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          Box(
            modifier = Modifier
              .size(10.dp)
              .background(
                color = when (candidate.confidence) {
                  Confidence.HIGH -> Color(0xFF00E676)
                  Confidence.MEDIUM -> Color(0xFFFFAB40)
                  Confidence.LOW -> Color(0xFFFF5252)
                },
                shape = RoundedCornerShape(50)
              )
          )
          Text(
            text = if (candidate.kind == Kind.WALLET) "WALLET DETECTED" else "BANK DETECTED",
            style = MaterialTheme.typography.labelLarge.copy(
              fontWeight = FontWeight.Bold,
              letterSpacing = 1.2.sp,
              fontSize = 12.sp
            ),
            color = Color(0xFFA1A1AA)
          )
        }

        IconButton(
          onClick = { /* More actions for detected bank details */ },
          modifier = Modifier.size(24.dp)
        ) {
          Icon(
            imageVector = Icons.Filled.MoreVert,
            contentDescription = "More Actions",
            tint = Color(0xFFA1A1AA)
          )
        }
      }

      // 2. Large Bold Monospace Account Number
      Text(
        text = candidate.number,
        style = MaterialTheme.typography.displayMedium.copy(
          fontFamily = FontFamily.Monospace,
          fontWeight = FontWeight.Bold,
          letterSpacing = 2.sp
        ),
        color = Color.White
      )

      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
      ) {
        Surface(
          color = Color(0xFF2C2C32),
          shape = RoundedCornerShape(50),
          modifier = Modifier.size(28.dp)
        ) {
          Box(contentAlignment = Alignment.Center) {
            Icon(
              imageVector = Icons.Filled.AccountBalance,
              contentDescription = "Bank Icon",
              tint = Color.White,
              modifier = Modifier.size(16.dp)
            )
          }
        }
        Text(
          text = candidate.bank?.name?.uppercase()
            ?: candidate.fintech?.name?.uppercase()
            ?: if (candidate.kind == Kind.WALLET) "MOBILE WALLET" else "UNKNOWN BANK",
          style = MaterialTheme.typography.titleMedium.copy(
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.8.sp
          ),
          color = Color(0xFFE4E4E7)
        )
      }

      candidate.suggestedFix?.let { fix ->
        Text(
          text = "Possible correction: $fix (tap to copy)",
          style = MaterialTheme.typography.bodyMedium,
          color = Color(0xFFFFAB40),
          modifier = Modifier.clickable { onCopyAccount(fix) }
        )
      }

      Spacer(Modifier.height(4.dp))

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(14.dp)
      ) {
        Button(
          onClick = { onCopyAccount(candidate.number) },
          colors = ButtonDefaults.buttonColors(
            containerColor = Color(0xFFE4E4E8),
            contentColor = Color(0xFF111113)
          ),
          shape = RoundedCornerShape(50.dp),
          modifier = Modifier
            .weight(1f)
            .height(48.dp)
        ) {
          Text(
            text = "Copy Number",
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)
          )
        }
      }
    }
  }
}
