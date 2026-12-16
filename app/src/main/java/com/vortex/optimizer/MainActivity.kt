package com.vortex.optimizer

import android.app.Activity
import android.app.ActivityManager
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import rikka.shizuku.Shizuku
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

class MainActivity : Activity() {

    companion object {
        private const val REQ_PICK_IMAGE = 2002
        private const val CUSTOM_IMG_NAME = "capa_custom.jpg"
        private const val PREF_NAME = "vortex_prefs"
        private const val KEY_USE_BG = "use_as_bg"
    }

    private var shellService: IShellService? = null
    private lateinit var txtStatus: TextView
    private lateinit var txtScreenInfo: TextView
    private lateinit var txtTelemetry: TextView
    private lateinit var txtLog: TextView
    private lateinit var logScroll: ScrollView
    private lateinit var btnAuth: Button
    private lateinit var gameSpinner: Spinner
    private lateinit var btnRes75: Button
    private lateinit var btnRes60: Button

    private lateinit var imgBanner: ImageView
    private lateinit var imgAppBg: ImageView
    private lateinit var bgScrim: View
    private lateinit var btnResetPhoto: TextView
    private lateinit var btnToggleBg: TextView

    private val appPackages = mutableListOf<String>()
    private val appLabels = mutableListOf<String>()

    private var maxHz = 60f
    private var physW = 1080
    private var physH = 2400
    private var physDpi = 420
    private var curW = 1080
    private var curH = 2400
    private var curDpi = 420

    private val userServiceArgs by lazy {
        Shizuku.UserServiceArgs(
            ComponentName(packageName, ShellUserService::class.java.name)
        )
            .daemon(false)
            .processNameSuffix("shell_service")
            .debuggable(false)
            .version(1)
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            shellService = IShellService.Stub.asInterface(binder)
            runOnUiThread {
                updateStatusUI()
                log("✅ Shizuku conectado! Lendo tela real...")
            }
            refreshDisplayFromShell()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            shellService = null
            runOnUiThread {
                updateStatusUI()
                log("⚠️ Serviço Shizuku desconectado.")
            }
        }
    }

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        runOnUiThread {
            checkAndBind()
            updateStatusUI()
        }
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        shellService = null
        runOnUiThread { updateStatusUI() }
    }

    private val permissionListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == 1001) {
            if (grantResult == PackageManager.PERMISSION_GRANTED) {
                log("✅ Permissão do Shizuku concedida!")
                checkAndBind()
            } else {
                log("❌ Permissão do Shizuku negada.")
            }
            updateStatusUI()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.parseColor("#070B14")
        window.navigationBarColor = Color.parseColor("#070B14")

        detectInitialDisplay()
        buildUI()
        loadInstalledGames()
        applyCustomOrDefaultBanner()

        Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
        Shizuku.addBinderDeadListener(binderDeadListener)
        Shizuku.addRequestPermissionResultListener(permissionListener)

        checkAndBind()
        updateStatusUI()
    }

    override fun onResume() {
        super.onResume()
        updateScreenLabels()
    }

    override fun onDestroy() {
        super.onDestroy()
        Shizuku.removeBinderReceivedListener(binderReceivedListener)
        Shizuku.removeBinderDeadListener(binderDeadListener)
        Shizuku.removeRequestPermissionResultListener(permissionListener)
        try {
            Shizuku.unbindUserService(userServiceArgs, serviceConnection, true)
        } catch (_: Throwable) {
        }
    }

    @Suppress("DEPRECATION")
    private fun openGalleryPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
        }
        try {
            startActivityForResult(intent, REQ_PICK_IMAGE)
        } catch (e: Throwable) {
            log("⚠️ Não foi possível abrir a galeria: ${e.message}")
        }
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_PICK_IMAGE && resultCode == RESULT_OK) {
            data?.data?.let { saveSelectedPhoto(it) }
        }
    }

    private fun saveSelectedPhoto(uri: Uri) {
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
            var sample = 1
            while (bounds.outWidth / sample > 1280 || bounds.outHeight / sample > 1280) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val bmp = contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            } ?: return

            val outFile = File(filesDir, CUSTOM_IMG_NAME)
            FileOutputStream(outFile).use { fos ->
                bmp.compress(Bitmap.CompressFormat.JPEG, 90, fos)
            }
            applyCustomOrDefaultBanner()
            log("🖼️ Foto aplicada na tela inicial!")
        } catch (e: Throwable) {
            log("⚠️ Erro ao salvar foto: ${e.message}")
        }
    }

    private fun createDefaultGamerBanner(): Bitmap {
        val w = 960
        val h = 420
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)

        val bgPaint = Paint().apply {
            shader = LinearGradient(
                0f, 0f, w.toFloat(), h.toFloat(),
                intArrayOf(
                    Color.parseColor("#091124"),
                    Color.parseColor("#0F233D"),
                    Color.parseColor("#06292B")
                ),
                null,
                Shader.TileMode.CLAMP
            )
        }
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bgPaint)

        val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(40, 0, 229, 255)
            strokeWidth = 3f
            style = Paint.Style.STROKE
        }
        for (x in -200..w + 200 step 70) {
            c.drawLine(x.toFloat(), h.toFloat(), (x + 190).toFloat(), 0f, gridPaint)
        }

        val cx = 750f
        val cy = 190f
        val r = 115f
        val hex = Path().apply {
            moveTo(cx, cy - r)
            lineTo(cx + r * 0.87f, cy - r * 0.5f)
            lineTo(cx + r * 0.87f, cy + r * 0.5f)
            lineTo(cx, cy + r)
            lineTo(cx - r * 0.87f, cy + r * 0.5f)
            lineTo(cx - r * 0.87f, cy - r * 0.5f)
            close()
        }
        c.drawPath(hex, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(160, 10, 18, 36)
            style = Paint.Style.FILL
        })
        c.drawPath(hex, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#00E5FF")
            strokeWidth = 8f
            style = Paint.Style.STROKE
        })

        val vbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#00FF9D")
            textSize = 96f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD_ITALIC)
            textAlign = Paint.Align.CENTER
        }
        c.drawText("VB", cx, cy + 34f, vbPaint)

        return bmp
    }

    private fun applyCustomOrDefaultBanner() {
        val customFile = File(filesDir, CUSTOM_IMG_NAME)
        val hasCustom = customFile.exists()
        val bmp = if (hasCustom) {
            BitmapFactory.decodeFile(customFile.absolutePath) ?: createDefaultGamerBanner()
        } else {
            createDefaultGamerBanner()
        }

        imgBanner.setImageBitmap(bmp)
        btnResetPhoto.visibility = if (hasCustom) View.VISIBLE else View.GONE

        val prefs = getSharedPreferences(PREF_NAME, MODE_PRIVATE)
        val useAsBg = prefs.getBoolean(KEY_USE_BG, false)
        if (useAsBg) {
            imgAppBg.setImageBitmap(bmp)
            imgAppBg.visibility = View.VISIBLE
            bgScrim.visibility = View.VISIBLE
            btnToggleBg.text = "🌄 Fundo: ON"
        } else {
            imgAppBg.visibility = View.GONE
            bgScrim.visibility = View.GONE
            btnToggleBg.text = "🌄 Fundo: OFF"
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun cardDrawable(bgHex: String, strokeHex: String): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor(bgHex))
            cornerRadius = dp(16).toFloat()
            setStroke(dp(1), Color.parseColor(strokeHex))
        }
    }

    private fun buttonDrawable(bgHex: String): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor(bgHex))
            cornerRadius = dp(12).toFloat()
        }
    }

    private fun pillDrawable(bgHex: String, strokeHex: String): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor(bgHex))
            cornerRadius = dp(20).toFloat()
            setStroke(dp(1), Color.parseColor(strokeHex))
        }
    }

    private fun detectInitialDisplay() {
        @Suppress("DEPRECATION")
        val disp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) display else windowManager.defaultDisplay
        val modes = disp?.supportedModes ?: emptyArray()
        maxHz = modes.maxOfOrNull { it.refreshRate } ?: 60f
        val mode = disp?.mode
        if (mode != null) {
            physW = mode.physicalWidth
            physH = mode.physicalHeight
            curW = physW
            curH = physH
        }
        physDpi = resources.displayMetrics.densityDpi
        curDpi = physDpi
    }

    private fun refreshDisplayFromShell() {
        val svc = shellService ?: return
        Thread {
            try {
                val sizeOut = svc.exec("wm size")
                val densOut = svc.exec("wm density")

                Regex("Physical size:\\s*(\\d+)x(\\d+)").find(sizeOut)?.let {
                    physW = it.groupValues[1].toInt()
                    physH = it.groupValues[2].toInt()
                }
                val ovSize = Regex("Override size:\\s*(\\d+)x(\\d+)").find(sizeOut)
                if (ovSize != null) {
                    curW = ovSize.groupValues[1].toInt()
                    curH = ovSize.groupValues[2].toInt()
                } else {
                    curW = physW
                    curH = physH
                }

                Regex("Physical density:\\s*(\\d+)").find(densOut)?.let {
                    physDpi = it.groupValues[1].toInt()
                }
                val ovDens = Regex("Override density:\\s*(\\d+)").find(densOut)
                curDpi = ovDens?.groupValues?.get(1)?.toInt() ?: physDpi

                runOnUiThread { updateScreenLabels() }
            } catch (_: Throwable) {
            }
        }.start()
    }

    private fun calcScaledRes(scale: Float): Triple<Int, Int, Int> {
        val rawW = ((physW * scale).toInt() / 2) * 2
        val targetW = maxOf(480, rawW)
        val ratio = targetW.toFloat() / physW.toFloat()
        val targetH = ((physH * ratio).toInt() / 2) * 2
        val targetDpi = maxOf(160, (physDpi * ratio).toInt())
        return Triple(targetW, targetH, targetDpi)
    }

    private fun getCurrentHz(): Int {
        @Suppress("DEPRECATION")
        val disp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) display else windowManager.defaultDisplay
        return disp?.mode?.refreshRate?.toInt() ?: 60
    }

    private fun getRamText(): String {
        return try {
            val am = getSystemService(ACTIVITY_SERVICE) as ActivityManager
            val mi = ActivityManager.MemoryInfo()
            am.getMemoryInfo(mi)
            val free = mi.availMem / (1024.0 * 1024.0 * 1024.0)
            val total = mi.totalMem / (1024.0 * 1024.0 * 1024.0)
            String.format(Locale.US, "%.1f/%.1fGB", free, total)
        } catch (_: Throwable) {
            "--"
        }
    }

    private fun getBatteryText(): String {
        return try {
            val intent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val tempTenths = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
            val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            String.format(Locale.US, "%.1f°C • %d%%", tempTenths / 10.0, level)
        } catch (_: Throwable) {
            "--°C"
        }
    }

    private fun updateScreenLabels() {
        val curHz = getCurrentHz()
        txtScreenInfo.text = "📐 ${curW}x${curH} (${curDpi} dpi)  •  ⚡ ${curHz}Hz / Máx ${maxHz.toInt()}Hz"
        txtTelemetry.text = "🌡️ ${getBatteryText()}  •  🧠 RAM livre: ${getRamText()}"
        val (w75, h75, d75) = calcScaledRes(0.75f)
        val (w60, h60, d60) = calcScaledRes(0.60f)
        btnRes75.text = "🎯 Gamer 75% (${w75}x${h75} • ${d75} dpi)"
        btnRes60.text = "🔥 Ultra FPS 60% (${w60}x${h60} • ${d60} dpi)"
    }

    private fun buildUI() {
        val rootContainer = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#070B14"))
        }

        imgAppBg = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            visibility = View.GONE
        }
        bgScrim = View(this).apply {
            setBackgroundColor(Color.parseColor("#CC070B14"))
            visibility = View.GONE
        }
        rootContainer.addView(imgAppBg, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))
        rootContainer.addView(bgScrim, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))

        val scroll = ScrollView(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(28))
        }

        val bannerBox = FrameLayout(this).apply {
            background = cardDrawable("#0B132B", "#00E5FF")
            setPadding(dp(1), dp(1), dp(1), dp(1))
            outlineProvider = ViewOutlineProvider.BACKGROUND
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(175)
            ).apply {
                setMargins(0, 0, 0, dp(12))
            }
        }

        imgBanner = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        bannerBox.addView(imgBanner, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))

        val bannerGradient = View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#1A000000"), Color.parseColor("#E6070B14"))
            )
        }
        bannerBox.addView(bannerGradient, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))

        val bannerOverlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.BOTTOM
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        bannerOverlay.addView(TextView(this).apply {
            text = "⚡ VORTEX BOOST v3"
            textSize = 21f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#00E5FF"))
        })
        bannerOverlay.addView(TextView(this).apply {
            text = "Hz Máximo • Redutor de Resolução • Turbo FPS"
            textSize = 12f
            setTextColor(Color.parseColor("#E2E8F0"))
            setPadding(0, dp(2), 0, dp(10))
        })

        val photoControls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val btnPickPhoto = TextView(this).apply {
            text = "🖼️ Trocar Foto"
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            background = pillDrawable("#B30F172A", "#00E5FF")
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setOnClickListener { openGalleryPicker() }
        }
        btnToggleBg = TextView(this).apply {
            text = "🌄 Fundo: OFF"
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#E2E8F0"))
            background = pillDrawable("#B30F172A", "#94A3B8")
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setOnClickListener {
                val prefs = getSharedPreferences(PREF_NAME, MODE_PRIVATE)
                val next = !prefs.getBoolean(KEY_USE_BG, false)
                prefs.edit().putBoolean(KEY_USE_BG, next).apply()
                applyCustomOrDefaultBanner()
            }
        }
        btnResetPhoto = TextView(this).apply {
            text = "↺ Padrão"
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#FDA4AF"))
            background = pillDrawable("#B31F1219", "#F43F5E")
            setPadding(dp(10), dp(6), dp(10), dp(6))
            visibility = View.GONE
            setOnClickListener {
                File(filesDir, CUSTOM_IMG_NAME).delete()
                applyCustomOrDefaultBanner()
                log("↺ Imagem padrão restaurada.")
            }
        }
        photoControls.addView(btnPickPhoto)
        photoControls.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(8), 1) })
        photoControls.addView(btnToggleBg)
        photoControls.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(8), 1) })
        photoControls.addView(btnResetPhoto)

        bannerOverlay.addView(photoControls)
        bannerBox.addView(bannerOverlay, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.
