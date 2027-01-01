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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import kotlin.math.roundToInt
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

data class OcrBlock(
  val text: String,
  val box: Rect?,
  val matchesNuban: Boolean = false,
  val nubanNumber: String? = null,
)

data class DetectedNuban(
  val candidate: NubanCandidate,
  val box: Rect?,
  val topY: Float = box?.top ?: Float.MAX_VALUE,
)

data class OcrScanResult(
  val blocks: List<OcrBlock>,
  val nubans: List<DetectedNuban>,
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
          val result = buildPrintedResult(visionText, imageW, imageH, size, still = false)

          if (result.blocks.isNotEmpty() || result.nubans.isNotEmpty()) {
            onResult(result)
          }
        }
        .addOnCompleteListener { imageProxy.close() }
    } catch (_: Exception) {
      // Recognizer already closed or similar: never leak the frame.
      imageProxy.close()
    }
  }

  private fun buildPrintedResult(
    visionText: com.google.mlkit.vision.text.Text,
    imgW: Int,
    imgH: Int,
    size: IntSize,
    still: Boolean,
  ): OcrScanResult {
    val positioned = ArrayList<PositionedLine>()
    val viewRects = ArrayList<Rect?>()

    for (block in visionText.textBlocks) {
      for (line in block.lines) {
        val bb = line.boundingBox
        positioned += PositionedLine(
          text = line.text,
          bounds = bb?.let { LineBounds(it.left.toFloat(), it.top.toFloat(), it.right.toFloat(), it.bottom.toFloat()) },
        )
        viewRects += bb?.let { mapToView(it, imgW, imgH, size) }
      }
    }

    val fuzzyBank: (String) -> Bank? = { NameMatcher.match(it).bank }
    val fuzzyFintech: (String) -> Fintech? = { NameMatcher.match(it).fintech }
    val matches = if (still) {
      nubanFilter.pickStillMatches(positioned, fuzzyBank, fuzzyFintech)
    } else {
      nubanFilter.filterMatches(positioned, fuzzyBank, fuzzyFintech)
    }

    val firstMatchByLine = HashMap<Int, LineMatch>()
    for (m in matches) firstMatchByLine.putIfAbsent(m.lineIndex, m)

    val blocks = positioned.mapIndexed { idx, line ->
      val num = firstMatchByLine[idx]?.candidate?.number
      OcrBlock(line.text, viewRects[idx], matchesNuban = num != null, nubanNumber = num)
    }
    val nubans = matches.map { m ->
      val rect = viewRects.getOrNull(m.lineIndex)
      DetectedNuban(m.candidate, rect, topY = rect?.top ?: m.lineIndex.toFloat())
    }
    return OcrScanResult(blocks, nubans)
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

      val matches = handwritingFilter.filterMatches(output.lines)
      val firstMatchByLine = HashMap<Int, LineMatch>()
      for (m in matches) firstMatchByLine.putIfAbsent(m.lineIndex, m)

      val blocks = output.lines.mapIndexed { idx, line ->
        val rect = Rect(line.box.left, line.box.top, line.box.right, line.box.bottom)
        val num = firstMatchByLine[idx]?.candidate?.number
        OcrBlock(line.text, rect, matchesNuban = num != null, nubanNumber = num)
      }
      val nubans = matches.map { m ->
        val rect = blocks.getOrNull(m.lineIndex)?.box
        DetectedNuban(m.candidate, rect, topY = rect?.top ?: m.lineIndex.toFloat())
      }
      if (blocks.isNotEmpty() || nubans.isNotEmpty()) {
        onResult(OcrScanResult(blocks, nubans))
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
    val matches = handwritingFilter.pickStillMatches(output.lines)
    val firstMatchByLine = HashMap<Int, LineMatch>()
    for (m in matches) firstMatchByLine.putIfAbsent(m.lineIndex, m)

    Log.d(
      "PaddleBench",
      "still det=${output.detMs}ms rec=${output.recMs}ms total=${output.totalMs}ms " +
          "lines=${output.lines.size} " +
          output.lines.joinToString(" | ") { "${it.rawText}->${it.text}(${it.decodedMode})" }
    )

    val blocks = output.lines.mapIndexed { idx, line ->
      val rect = mapToView(
        android.graphics.Rect(
          line.box.left.toInt(),
          line.box.top.toInt(),
          line.box.right.toInt(),
          line.box.bottom.toInt(),
        ),
        bitmap.width, bitmap.height, size
      )
      val num = firstMatchByLine[idx]?.candidate?.number
      OcrBlock(
        line.text,
        rect,
        matchesNuban = num != null,
        nubanNumber = num,
      )
    }
    val nubans = matches.map { m ->
      val rect = blocks.getOrNull(m.lineIndex)?.box
      DetectedNuban(m.candidate, rect, topY = rect?.top ?: m.lineIndex.toFloat())
    }
    return OcrScanResult(blocks, nubans)
  }


  private fun printedStill(bitmap: Bitmap, onDone: (OcrScanResult?) -> Unit) {
    recognizer.process(InputImage.fromBitmap(bitmap, 0))
      .addOnSuccessListener(workerExecutor) { visionText ->
        val size = viewSize()
        val result = buildPrintedResult(visionText, bitmap.width, bitmap.height, size, still = true)
        onDone(result)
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
  var detectedNubans by remember { mutableStateOf<List<DetectedNuban>>(emptyList()) }
  var selectedNubanNumber by remember { mutableStateOf<String?>(null) }
  var lastTextAt by remember { mutableLongStateOf(0L) }

  // Merged Live + Capture state: live scans continuously until the shutter freezes a frame.
  var captured by remember { mutableStateOf<Bitmap?>(null) }
  var scanning by remember { mutableStateOf(false) }
  var noResult by remember { mutableStateOf(false) }
  val stillResults = remember { HashMap<Boolean, OcrScanResult?>() } // handwriting? -> cached still result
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
      isPaused = { captured != null || scanning },
      isLocked = { detectedNubans.isNotEmpty() && detectedNubans.all { it.candidate.confidence == Confidence.HIGH } },
      isHandwriting = { handwritingMode },
      viewSize = { previewSize },
      onHandwritingUnavailable = { message ->
        ContextCompat.getMainExecutor(context).execute {
          handwritingMode = false
          detectedNubans = emptyList()
          selectedNubanNumber = null
          Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        }
      },
      onResult = { result ->
        if (captured == null && !scanning) {
          if (result.blocks.isNotEmpty()) {
            blocks = result.blocks
            lastTextAt = SystemClock.elapsedRealtime()
          }
          if (result.nubans.isNotEmpty()) {
            detectedNubans = result.nubans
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
      executor.execute { analyzer.closeModel() }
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

  // Re-apply zoom ratio on camera rebind or zoomRatio change.
  LaunchedEffect(camera, zoomRatio, minZoomRatio, maxZoomRatio) {
    camera?.cameraControl?.setZoomRatio(zoomRatio.coerceIn(minZoomRatio, maxZoomRatio))
  }

  // Clear stale live text and NUBAN votes after the camera points away.
  LaunchedEffect(Unit) {
    while (true) {
      delay(500.milliseconds)
      if (captured == null && !scanning && (blocks.isNotEmpty() || detectedNubans.isNotEmpty()) &&
        SystemClock.elapsedRealtime() - lastTextAt > STALE_TEXT_MS
      ) {
        blocks = emptyList()
        detectedNubans = emptyList()
        selectedNubanNumber = null
        nubanFilter.reset()
        analyzerRef?.resetHandwriting()
      }
    }
  }

  fun showStill(result: OcrScanResult?) {
    blocks = result?.blocks ?: emptyList()
    detectedNubans = result?.nubans ?: emptyList()
    selectedNubanNumber = detectedNubans.firstOrNull()?.candidate?.number
    noResult = detectedNubans.isEmpty()
  }

  /** Reads the frozen photo in the active mode, keeping the sweep visible for a minimum time. */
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
        if (captured === bitmap) {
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
    detectedNubans = emptyList()
    selectedNubanNumber = null
    lastTextAt = 0L
    stillResults.clear()
    nubanFilter.reset()
    analyzerRef?.resetHandwriting()
  }

  fun dismissResult() {
    if (captured != null) {
      clearStill()
    } else {
      selectedIndex = null
      blocks = emptyList()
      detectedNubans = emptyList()
      selectedNubanNumber = null
      lastTextAt = 0L
      nubanFilter.reset()
      analyzerRef?.resetHandwriting()
    }
  }

  fun takePhoto() {
    val analyzer = analyzerRef ?: return
    val ic = imageCaptureRef ?: return
    if (scanning || captured != null) return
    // Clear any in-flight live state immediately so stale live boxes never linger over the still.
    scanning = true
    noResult = false
    selectedIndex = null
    blocks = emptyList()
    detectedNubans = emptyList()
    selectedNubanNumber = null
    nubanFilter.reset()
    analyzer.resetHandwriting()
    analyzer.capture(ic) { bitmap ->
      ContextCompat.getMainExecutor(context).execute {
        if (bitmap == null) {
          scanning = false
          Toast.makeText(context, "Could not take the photo. Try again.", Toast.LENGTH_SHORT).show()
        } else {
          captured = bitmap
          scanCaptured(bitmap, handwritingMode)
        }
      }
    }
  }

  fun switchHandwritingMode(toHandwriting: Boolean) {
    if (toHandwriting == handwritingMode || scanning) return
    handwritingMode = toHandwriting
    selectedIndex = null
    nubanFilter.reset()
    analyzerRef?.resetHandwriting()
    val still = captured
    if (still != null) {
      // Re-use cached scan on the same frozen photo, or re-scan it in the newly selected mode.
      if (stillResults.containsKey(handwritingMode)) {
        showStill(stillResults[handwritingMode])
      } else {
        blocks = emptyList()
        detectedNubans = emptyList()
        selectedNubanNumber = null
        noResult = false
        scanCaptured(still, handwritingMode)
      }
    } else {
      blocks = emptyList()
      detectedNubans = emptyList()
      selectedNubanNumber = null
      lastTextAt = 0L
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

  val isFrozen = captured != null
  val selectedBlock = selectedIndex?.let { blocks.getOrNull(it) }
  val allText = remember(blocks) { blocks.joinToString("\n") { it.text } }
  val hasFlash = camera?.cameraInfo?.hasFlashUnit() == true
  val activeNubanNumber = selectedNubanNumber
    ?.takeIf { n -> detectedNubans.any { it.candidate.number == n } }
    ?: detectedNubans.firstOrNull()?.candidate?.number

  Box(
    modifier = Modifier
      .fillMaxSize()
      .background(Color.Black)
      .then(
        if (!isFrozen && !scanning) {
          Modifier.pointerInput(camera, minZoomRatio, maxZoomRatio) {
            detectTransformGestures { _, _, zoomChange, _ ->
              if (captured == null && !scanning) {
                zoomRatio = (zoomRatio * zoomChange).coerceIn(minZoomRatio, maxZoomRatio)
              }
            }
          }
        } else {
          Modifier
        }
      )
  ) {
    // Centered group: Printed | Handwriting pill locked just above a dead-center 4:3 preview.
    // The matching bottom Spacer keeps the preview centered so it never drifts down toward the card.
    Column(
      modifier = Modifier
        .align(Alignment.Center)
        .fillMaxWidth(),
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      ModeSegmentedPill(
        isHandwriting = handwritingMode,
        enabled = !scanning,
        onSelect = { switchHandwritingMode(it) },
      )

      Spacer(Modifier.height(12.dp))

      // 4:3 Camera Feed Container
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .aspectRatio(4f / 3f)
          .clip(RoundedCornerShape(16.dp))
          .background(Color.DarkGray)
          .onSizeChanged { previewSize = it }
      ) {
        AndroidView(
          modifier = Modifier.fillMaxSize(),
          factory = { previewView }
        )

        val stillImage = remember(captured) { captured?.asImageBitmap() }
        stillImage?.let { frame ->
          Image(
            bitmap = frame,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
          )
        }

        // Viewfinder guide & concise mode hint (live only)
        if (!isFrozen && !scanning) {
          if (handwritingMode) {
            HandwritingBandOverlay()
          } else {
            ViewfinderOverlay()
          }
          if (detectedNubans.isEmpty()) {
            Text(
              text = if (handwritingMode) {
                "Place handwritten bank & number inside the box"
              } else {
                "Point at printed text, or tap shutter to freeze"
              },
              color = Color.White,
              style = MaterialTheme.typography.labelLarge,
              modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 12.dp)
                .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(50.dp))
                .padding(horizontal = 12.dp, vertical = 6.dp)
            )
          }
        }

        if (scanning && isFrozen) ScanningSweep()

        // Single-pass Canvas for bounding boxes inside the 4:3 viewport
        Canvas(
          modifier = Modifier
            .fillMaxSize()
            .then(
              if (isFrozen && !scanning) {
                Modifier.pointerInput(blocks, detectedNubans) {
                  detectTapGestures { tapOffset ->
                    val hit = blocks.indexOfLast { it.box?.contains(tapOffset) == true }
                    if (hit == -1) {
                      selectedIndex = null
                      return@detectTapGestures
                    }
                    val tappedNuban = blocks[hit].nubanNumber
                    if (tappedNuban != null && detectedNubans.size > 1) {
                      selectedNubanNumber = tappedNuban
                      selectedIndex = null
                    } else {
                      selectedIndex = if (hit == selectedIndex) null else hit
                    }
                  }
                }
              } else {
                Modifier
              }
            )
        ) {
          val selectedStroke = 3.dp.toPx()
          val activeNubanStroke = 3.5.dp.toPx()
          val secondaryNubanStroke = 2.dp.toPx()
          val defaultStroke = 1.5.dp.toPx()
          val defaultColor = Color.White.copy(alpha = 0.7f)
          val activeNubanColor = Color(0xFF00E676)
          val secondaryNubanColor = Color(0xFFFFD54F)

          blocks.forEachIndexed { index, block ->
            val r = block.box ?: return@forEachIndexed
            val selected = index == selectedIndex
            val isActiveNuban = block.nubanNumber != null && block.nubanNumber == activeNubanNumber
            val isSecondaryNuban = block.nubanNumber != null && !isActiveNuban

            val color = when {
              selected -> Color.Yellow
              isActiveNuban -> activeNubanColor
              isSecondaryNuban -> secondaryNubanColor
              else -> defaultColor
            }
            val width = when {
              selected -> selectedStroke
              isActiveNuban -> activeNubanStroke
              isSecondaryNuban -> secondaryNubanStroke
              else -> defaultStroke
            }
            drawRect(color = color, topLeft = r.topLeft, size = r.size, style = Stroke(width = width))
          }
        }

        // Contextual Copy chip anchored to the tapped bounding box when frozen
        if (isFrozen && !scanning) {
          val anchor = selectedBlock?.box
          if (selectedBlock != null && anchor != null) {
            BoxCopyChip(
              anchor = anchor,
              onCopy = {
                copyText("Recognized text", selectedBlock.text)
                selectedIndex = null
              },
            )
          }

          // Secondary Copy all pill tucked in the top-right corner of the frozen frame
          if (blocks.isNotEmpty()) {
            Surface(
              onClick = { copyText("Recognized text", allText) },
              shape = RoundedCornerShape(50.dp),
              color = Color(0xFF1E1E22).copy(alpha = 0.88f),
              modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(10.dp),
            ) {
              Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
              ) {
                Icon(
                  imageVector = Icons.Filled.ContentCopy,
                  contentDescription = "Copy all text",
                  tint = Color.White,
                  modifier = Modifier.size(15.dp),
                )
                Text(
                  text = "Copy all",
                  color = Color.White,
                  style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                )
              }
            }
          }
        }

        // One-tap recovery banner when a frozen scan finds no account number
        if (isFrozen && !scanning && noResult) {
          Surface(
            color = Color.Black.copy(alpha = 0.78f),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
              .align(Alignment.BottomCenter)
              .padding(12.dp),
          ) {
            Column(
              horizontalAlignment = Alignment.CenterHorizontally,
              modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
              Text(
                text = if (handwritingMode) "No account number found in handwriting"
                else "No account number found in printed mode",
                color = Color.White,
                style = MaterialTheme.typography.labelLarge,
              )
              Spacer(Modifier.height(6.dp))
              FilledTonalButton(onClick = { switchHandwritingMode(!handwritingMode) }) {
                Text(if (handwritingMode) "Try Printed Mode" else "Scan as Handwriting")
              }
            }
          }
        }
      }

      Spacer(Modifier.height(56.dp)) // balances ModeSegmentedPill (44dp) + gap (12dp)
    }

    // Top Floating Bar: camera utilities only (Flash + Zoom)
    if (hasFlash || maxZoomRatio > 1f) {
      Box(
        modifier = Modifier
          .align(Alignment.TopCenter)
          .statusBarsPadding()
          .padding(top = 16.dp)
      ) {
        TopFloatingBar(
          isTorchOn = isTorchOn,
          hasFlash = hasFlash,
          zoomEnabled = !isFrozen && !scanning,
          zoomRatio = zoomRatio,
          maxZoomRatio = maxZoomRatio,
          onToggleFlash = { isTorchOn = !isTorchOn },
          onToggleZoom = {
            zoomRatio = if (zoomRatio < 1.8f) {
              2f.coerceAtMost(maxZoomRatio)
            } else {
              1f
            }
          },
        )
      }
    }

    // Bottom slot: Shutter when no result card is showing; NubanResultCard takes over when found.
    if (detectedNubans.isEmpty()) {
      Box(
        modifier = Modifier
          .align(Alignment.BottomCenter)
          .navigationBarsPadding()
          .padding(bottom = 20.dp)
      ) {
        ShutterButton(
          hasPhoto = isFrozen,
          busy = scanning,
          onClick = { if (isFrozen) clearStill() else takePhoto() }
        )
      }
    } else {
      Box(
        modifier = Modifier
          .align(Alignment.BottomCenter)
          .fillMaxWidth()
          .navigationBarsPadding()
          .padding(20.dp)
      ) {
        if (detectedNubans.size > 1 && isFrozen) {
          MultiNubanCard(
            nubans = detectedNubans,
            activeNumber = activeNubanNumber,
            onSelect = { selectedNubanNumber = it },
            onCopyAccount = { copyText("NUBAN account number", it) },
            onDismiss = { dismissResult() },
          )
        } else {
          val topCandidate = detectedNubans.first().candidate
          val extraCount = if (!isFrozen) (detectedNubans.size - 1).coerceAtLeast(0) else 0
          NubanResultCard(
            candidate = topCandidate,
            isFrozen = isFrozen,
            extraCount = extraCount,
            onPickAll = { takePhoto() },
            onCopyAccount = { copyText("NUBAN account number", it) },
            onDismiss = { dismissResult() },
            onVerify = { accountNum ->
              Toast.makeText(context, "Verifying $accountNum...", Toast.LENGTH_SHORT).show()
            }
          )
        }
      }
    }
  }
}

// ---------------------------------------------------------------------------
// UI composables
// ---------------------------------------------------------------------------

@Composable
private fun TopFloatingBar(
  isTorchOn: Boolean,
  hasFlash: Boolean,
  zoomEnabled: Boolean,
  zoomRatio: Float,
  maxZoomRatio: Float,
  onToggleFlash: () -> Unit,
  onToggleZoom: () -> Unit,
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
      if (hasFlash) {
        IconButton(onClick = onToggleFlash) {
          Icon(
            imageVector = if (isTorchOn) Icons.Filled.FlashOn else Icons.Filled.FlashOff,
            contentDescription = "Flash",
            tint = if (isTorchOn) Color(0xFFFFD600) else Color.White
          )
        }
      }

      if (maxZoomRatio > 1f) {
        Surface(
          onClick = onToggleZoom,
          enabled = zoomEnabled,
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
              color = if (zoomEnabled) Color.White else Color.White.copy(alpha = 0.45f)
            )
          }
        }
      }
    }
  }
}

@Composable
private fun ModeSegmentedPill(
  isHandwriting: Boolean,
  enabled: Boolean,
  onSelect: (Boolean) -> Unit,
) {
  Surface(
    shape = RoundedCornerShape(50.dp),
    color = Color(0xFF1E1E22).copy(alpha = 0.95f),
    tonalElevation = 6.dp,
    modifier = Modifier.heightIn(min = 44.dp),
  ) {
    Row(
      modifier = Modifier.padding(4.dp),
      horizontalArrangement = Arrangement.spacedBy(4.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      ModeTextTab(
        label = "Printed",
        selected = !isHandwriting,
        enabled = enabled,
        onClick = { onSelect(false) },
      )
      ModeTextTab(
        label = "Handwriting",
        selected = isHandwriting,
        enabled = enabled,
        onClick = { onSelect(true) },
      )
    }
  }
}

@Composable
private fun ModeTextTab(
  label: String,
  selected: Boolean,
  enabled: Boolean,
  onClick: () -> Unit,
) {
  Surface(
    onClick = onClick,
    enabled = enabled,
    shape = RoundedCornerShape(50.dp),
    color = if (selected) Color.White else Color.Transparent,
  ) {
    Box(
      modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp),
      contentAlignment = Alignment.Center,
    ) {
      Text(
        text = label,
        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
        color = when {
          !enabled && selected -> Color.Black.copy(alpha = 0.6f)
          !enabled -> Color.White.copy(alpha = 0.4f)
          selected -> Color.Black
          else -> Color.White.copy(alpha = 0.85f)
        },
      )
    }
  }
}

/** Places a compact Copy chip centered above [anchor], flipping below if near the top edge. */
@Composable
private fun BoxCopyChip(
  anchor: Rect,
  onCopy: () -> Unit,
) {
  Layout(
    modifier = Modifier.fillMaxSize(),
    content = {
      Surface(
        onClick = onCopy,
        shape = RoundedCornerShape(50.dp),
        color = Color(0xFF1C1C1E).copy(alpha = 0.94f),
        border = BorderStroke(1.dp, Color.Yellow.copy(alpha = 0.9f)),
        shadowElevation = 6.dp,
      ) {
        Row(
          modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Icon(
            imageVector = Icons.Filled.ContentCopy,
            contentDescription = "Copy selected text",
            tint = Color.Yellow,
            modifier = Modifier.size(16.dp),
          )
          Text(
            text = "Copy",
            color = Color.White,
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
          )
        }
      }
    },
  ) { measurables, constraints ->
    val placeable = measurables.first().measure(
      constraints.copy(minWidth = 0, minHeight = 0)
    )
    val margin = 8.dp.roundToPx()
    val gap = 6.dp.roundToPx()

    val maxX = (constraints.maxWidth - placeable.width - margin).coerceAtLeast(margin)
    val x = (anchor.center.x - placeable.width / 2f).roundToInt().coerceIn(margin, maxX)

    val aboveY = anchor.top.roundToInt() - gap - placeable.height
    val belowY = anchor.bottom.roundToInt() + gap
    val maxY = (constraints.maxHeight - placeable.height - margin).coerceAtLeast(margin)
    val y = if (aboveY >= margin) aboveY.coerceAtMost(maxY) else belowY.coerceIn(margin, maxY)

    layout(constraints.maxWidth, constraints.maxHeight) {
      placeable.placeRelative(x, y)
    }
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
internal fun NubanResultCard(
  candidate: NubanCandidate,
  isFrozen: Boolean,
  extraCount: Int = 0,
  onPickAll: () -> Unit = {},
  onCopyAccount: (String) -> Unit,
  onDismiss: () -> Unit,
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

        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          IconButton(
            onClick = { /* More actions for detected bank details */ },
            modifier = Modifier.size(28.dp)
          ) {
            Icon(
              imageVector = Icons.Filled.MoreVert,
              contentDescription = "More Actions",
              tint = Color(0xFFA1A1AA),
              modifier = Modifier.size(20.dp)
            )
          }
          IconButton(
            onClick = onDismiss,
            modifier = Modifier.size(28.dp)
          ) {
            Icon(
              imageVector = Icons.Filled.Close,
              contentDescription = if (isFrozen) "Retake" else "Dismiss",
              tint = Color(0xFFE4E4E7),
              modifier = Modifier.size(20.dp)
            )
          }
        }
      }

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

      if (extraCount > 0) {
        FilledTonalButton(
          onClick = onPickAll,
          shape = RoundedCornerShape(50.dp),
          modifier = Modifier.fillMaxWidth()
        ) {
          Text(
            text = "+$extraCount more found • Freeze to pick all",
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
          )
        }
      }
    }
  }
}

@Composable
internal fun MultiNubanCard(
  nubans: List<DetectedNuban>,
  activeNumber: String?,
  onSelect: (String) -> Unit,
  onCopyAccount: (String) -> Unit,
  onDismiss: () -> Unit,
) {
  Surface(
    color = Color(0xFF1C1C1E),
    shape = RoundedCornerShape(28.dp),
    tonalElevation = 12.dp,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(
      modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          text = "${nubans.size} ACCOUNTS FOUND",
          style = MaterialTheme.typography.labelLarge.copy(
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.2.sp,
            fontSize = 12.sp,
          ),
          color = Color(0xFFA1A1AA),
        )
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          IconButton(
            onClick = { /* More actions */ },
            modifier = Modifier.size(28.dp),
          ) {
            Icon(
              imageVector = Icons.Filled.MoreVert,
              contentDescription = "More Actions",
              tint = Color(0xFFA1A1AA),
              modifier = Modifier.size(20.dp),
            )
          }
          IconButton(
            onClick = onDismiss,
            modifier = Modifier.size(28.dp),
          ) {
            Icon(
              imageVector = Icons.Filled.Close,
              contentDescription = "Retake",
              tint = Color(0xFFE4E4E7),
              modifier = Modifier.size(20.dp),
            )
          }
        }
      }

      Column(
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(max = 220.dp)
          .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        nubans.forEach { item ->
          val c = item.candidate
          val selected = c.number == activeNumber
          val bankLabel = c.bank?.name?.uppercase()
            ?: c.fintech?.name?.uppercase()
            ?: if (c.kind == Kind.WALLET) "MOBILE WALLET" else "UNKNOWN BANK"

          Surface(
            onClick = { onSelect(c.number) },
            shape = RoundedCornerShape(16.dp),
            color = if (selected) Color(0xFF2B2B31) else Color(0xFF232327),
            border = if (selected) BorderStroke(1.dp, Color(0xFF00E676)) else null,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              Box(
                modifier = Modifier
                  .size(9.dp)
                  .background(
                    color = when (c.confidence) {
                      Confidence.HIGH -> Color(0xFF00E676)
                      Confidence.MEDIUM -> Color(0xFFFFAB40)
                      Confidence.LOW -> Color(0xFFFF5252)
                    },
                    shape = RoundedCornerShape(50),
                  )
              )

              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = c.number,
                  style = MaterialTheme.typography.titleMedium.copy(
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.2.sp,
                  ),
                  color = Color.White,
                )
                Text(
                  text = bankLabel,
                  style = MaterialTheme.typography.labelMedium,
                  color = Color(0xFFA1A1AA),
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                c.suggestedFix?.let { fix ->
                  Text(
                    text = "Possible fix: $fix (tap to copy)",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFFFFAB40),
                    modifier = Modifier.clickable { onCopyAccount(fix) },
                  )
                }
              }

              IconButton(
                onClick = { onCopyAccount(c.number) },
                modifier = Modifier.size(36.dp),
              ) {
                Icon(
                  imageVector = Icons.Filled.ContentCopy,
                  contentDescription = "Copy ${c.number}",
                  tint = Color(0xFFE4E4E7),
                  modifier = Modifier.size(18.dp),
                )
              }
            }
          }
        }
      }
    }
  }
}
