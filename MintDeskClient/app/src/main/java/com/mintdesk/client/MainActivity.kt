package com.mintdesk.client

import android.app.Activity
import android.app.AlertDialog
import android.app.PendingIntent
import android.content.ContentUris
import android.content.Intent
import android.content.pm.PackageInstaller
import android.graphics.SurfaceTexture
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.provider.Settings
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.InputDevice
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : Activity() {
    private lateinit var videoView: TextureView
    private lateinit var videoContainer: FrameLayout
    private lateinit var remoteCursorView: RemoteCursorView
    private lateinit var controlBar: LinearLayout
    private lateinit var hostInput: EditText
    private lateinit var portInput: EditText
    private lateinit var connectButton: Button
    private lateinit var saveDeviceButton: Button
    private lateinit var gnsTestButton: Button
    private lateinit var mouseTestButton: Button
    private lateinit var keyboardButton: Button
    private lateinit var gameModeButton: Button
    private lateinit var keyboardInput: EditText
    private lateinit var statusText: TextView
    private lateinit var devicePanel: LinearLayout
    private lateinit var deviceCard: LinearLayout
    private lateinit var deviceNameText: TextView
    private lateinit var deviceAddressText: TextView
    private lateinit var deviceStatusText: TextView
    private lateinit var deviceConnectButton: Button
    private lateinit var checkUpdateButton: Button
    private lateinit var filePanel: LinearLayout
    private lateinit var filePanelTitle: TextView
    private lateinit var filePanelStatus: TextView
    private lateinit var fileListContainer: LinearLayout
    private lateinit var historyToggleButton: Button
    private lateinit var historyFilesScroll: ScrollView
    private lateinit var historyListContainer: LinearLayout
    private lateinit var sendFileButton: Button

    private val mainHandler = Handler(Looper.getMainLooper())
    private var surface: Surface? = null
    private var receiver: H264SocketReceiver? = null
    private var streamVideoWidth = VIDEO_WIDTH
    private var streamVideoHeight = VIDEO_HEIGHT
    private val unicodeSymbolKeys = mutableSetOf<Int>()
    private var videoTouchActive = false
    private var leftButtonDown = false
    private var mousePrimaryDown = false
    private var mouseSecondaryDown = false
    private var sawMouseButtonPress = false
    private var gameModeEnabled = false
    private var longPressSent = false
    private var lastScrollY = 0f
    private var keyboardTextChanging = false
    private var longPressRunnable: Runnable? = null
    private var remotePointerX = 0.5f
    private var remotePointerY = 0.5f
    private var touchDownX = 0f
    private var touchDownY = 0f
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var touchMoved = false
    private var hasLastGameMouse = false
    private var remoteFullscreen = false
    private var filePanelVisible = false
    private var historyExpanded = false
    private var historyFileCount = 0
    private var updateInProgress = false
    private var pendingUpdateApk: File? = null
    private val pendingRemoteFiles = linkedMapOf<String, Long>()
    private var lastGameMouseX = 0f
    private var lastGameMouseY = 0f

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        videoView = findViewById(R.id.videoView)
        videoContainer = findViewById(R.id.videoContainer)
        remoteCursorView = findViewById(R.id.remoteCursorView)
        controlBar = findViewById(R.id.controlBar)
        hostInput = findViewById(R.id.hostInput)
        portInput = findViewById(R.id.portInput)
        connectButton = findViewById(R.id.connectButton)
        saveDeviceButton = findViewById(R.id.saveDeviceButton)
        gnsTestButton = findViewById(R.id.gnsTestButton)
        mouseTestButton = findViewById(R.id.mouseTestButton)
        keyboardButton = findViewById(R.id.keyboardButton)
        gameModeButton = findViewById(R.id.gameModeButton)
        keyboardInput = findViewById(R.id.keyboardInput)
        statusText = findViewById(R.id.statusText)
        devicePanel = findViewById(R.id.devicePanel)
        deviceCard = findViewById(R.id.deviceCard)
        deviceNameText = findViewById(R.id.deviceNameText)
        deviceAddressText = findViewById(R.id.deviceAddressText)
        deviceStatusText = findViewById(R.id.deviceStatusText)
        deviceConnectButton = findViewById(R.id.deviceConnectButton)
        checkUpdateButton = findViewById(R.id.checkUpdateButton)
        filePanel = findViewById(R.id.filePanel)
        filePanelTitle = findViewById(R.id.filePanelTitle)
        filePanelStatus = findViewById(R.id.filePanelStatus)
        fileListContainer = findViewById(R.id.fileListContainer)
        historyToggleButton = findViewById(R.id.historyToggleButton)
        historyFilesScroll = findViewById(R.id.historyFilesScroll)
        historyListContainer = findViewById(R.id.historyListContainer)
        sendFileButton = findViewById(R.id.sendFileButton)

        loadSavedDevice()

        runCatching { NativeGns.selfTest() }
            .onSuccess { setStatus("Native GNS: $it") }
            .onFailure { setStatus("Native GNS failed: ${it.message}") }

        videoView.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(
                surfaceTexture: SurfaceTexture,
                width: Int,
                height: Int
            ) {
                surface?.release()
                surface = Surface(surfaceTexture)
                adjustVideoLayout()
                setStatus("Video surface ready. Start MintDeskHost, then tap Connect.")
                connectButton.isEnabled = true
            }

            override fun onSurfaceTextureSizeChanged(
                surfaceTexture: SurfaceTexture,
                width: Int,
                height: Int
            ) {
                adjustVideoLayout()
            }

            override fun onSurfaceTextureDestroyed(surfaceTexture: SurfaceTexture): Boolean {
                stopReceiver()
                surface?.release()
                surface = null
                connectButton.isEnabled = false
                setStatus("Video surface destroyed.")
                return true
            }

            override fun onSurfaceTextureUpdated(surfaceTexture: SurfaceTexture) = Unit
        }

        connectButton.setOnClickListener {
            if (receiver == null) {
                startReceiver()
            } else {
                stopReceiver()
                setStatus("Disconnected.")
            }
        }

        saveDeviceButton.setOnClickListener {
            saveCurrentDevice(showToast = true)
            updateSavedDeviceUi()
        }

        deviceConnectButton.setOnClickListener {
            if (receiver == null) {
                startReceiver()
            }
        }

        checkUpdateButton.setOnClickListener { checkForAppUpdate() }

        deviceCard.setOnClickListener {
            if (receiver == null) {
                startReceiver()
            }
        }

        gnsTestButton.setOnClickListener {
            startGnsHelloTest()
        }

        mouseTestButton.setOnClickListener {
            sendMouseTest()
        }

        keyboardButton.setOnClickListener {
            showRemoteKeyboard()
        }

        gameModeButton.setOnClickListener { toggleGameMode() }

        findViewById<Button>(R.id.refreshFilesButton).setOnClickListener {
            refreshFileList()
        }
        findViewById<Button>(R.id.closeFilesButton).setOnClickListener {
            hideFilePanel()
        }
        historyToggleButton.setOnClickListener {
            setHistoryExpanded(!historyExpanded)
        }
        sendFileButton.setOnClickListener {
            chooseFileForPc()
        }

        keyboardInput.setOnKeyListener { _, _, keyEvent ->
            val activeReceiver = receiver ?: return@setOnKeyListener false
            handleRemoteKeyEvent(activeReceiver, keyEvent)
        }
        keyboardInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit

            override fun afterTextChanged(editable: Editable) {
                if (keyboardTextChanging || editable.isEmpty()) {
                    return
                }

                val text = editable.toString()
                keyboardTextChanging = true
                editable.clear()
                keyboardTextChanging = false
                sendRemoteText(text)
            }
        })

        videoContainer.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            adjustVideoLayout()
        }

        videoContainer.setOnCapturedPointerListener { _, event ->
            val activeReceiver = receiver ?: return@setOnCapturedPointerListener false
            if (!gameModeEnabled || !isMouseLikeEvent(event)) {
                return@setOnCapturedPointerListener false
            }
            handleGameMouseEvent(event, activeReceiver)
        }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        val activeReceiver = receiver

        if (filePanelVisible && isRawPointInsideView(filePanel, event.rawX, event.rawY)) {
            return super.dispatchTouchEvent(event)
        }

        if (activeReceiver != null && ::videoContainer.isInitialized) {
            if (gameModeEnabled) {
                if (isMouseLikeEvent(event)) {
                    if (handleGameMouseEvent(event, activeReceiver)) {
                        return true
                    }
                } else if (handleGameTouchEvent(event, activeReceiver)) {
                    return true
                }
            } else {
                if (isMouseLikeEvent(event) && handleMouseEvent(event, activeReceiver)) {
                    return true
                }
            }

            if (event.pointerCount >= 2) {
                return handleTwoFingerScroll(event, activeReceiver)
            }

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    videoTouchActive = isRawPointInsideVideoContainer(event.rawX, event.rawY)
                    if (videoTouchActive) {
                        touchDownX = event.rawX
                        touchDownY = event.rawY
                        lastTouchX = event.rawX
                        lastTouchY = event.rawY
                        touchMoved = false
                        leftButtonDown = false
                        longPressSent = false
                        sendDirectTouch(event, H264SocketReceiver.POINTER_MOVE, activeReceiver)
                        scheduleRightClick(event.rawX, event.rawY, activeReceiver)
                        return true
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    if (videoTouchActive) {
                        val dx = event.rawX - lastTouchX
                        val dy = event.rawY - lastTouchY
                        val totalDx = event.rawX - touchDownX
                        val totalDy = event.rawY - touchDownY
                        if (kotlin.math.hypot(totalDx, totalDy) > TOUCH_TAP_SLOP_PX) {
                            touchMoved = true
                            cancelRightClick()
                            if (!leftButtonDown && !longPressSent) {
                                sendDirectTouch(
                                    event,
                                    H264SocketReceiver.POINTER_DOWN,
                                    activeReceiver
                                )
                                leftButtonDown = true
                            }
                        }
                        lastTouchX = event.rawX
                        lastTouchY = event.rawY
                        sendDirectTouch(event, H264SocketReceiver.POINTER_MOVE, activeReceiver)
                        return true
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (videoTouchActive) {
                        cancelRightClick()
                        if (event.actionMasked == MotionEvent.ACTION_UP) {
                            when {
                                leftButtonDown -> {
                                    sendDirectTouch(
                                        event,
                                        H264SocketReceiver.POINTER_UP,
                                        activeReceiver
                                    )
                                }
                                !longPressSent -> {
                                    sendDirectTouch(
                                        event,
                                        H264SocketReceiver.POINTER_DOWN,
                                        activeReceiver
                                    )
                                    sendDirectTouch(
                                        event,
                                        H264SocketReceiver.POINTER_UP,
                                        activeReceiver
                                    )
                                }
                            }
                        }
                        videoTouchActive = false
                        leftButtonDown = false
                        return true
                    }
                }
            }
        }

        return super.dispatchTouchEvent(event)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        val activeReceiver = receiver

        if (gameModeEnabled && activeReceiver != null && isMouseLikeEvent(event)) {
            if (handleGameMouseEvent(event, activeReceiver)) {
                return true
            }
        }

        if (activeReceiver != null &&
            ::videoContainer.isInitialized &&
            isMouseLikeEvent(event) &&
            isRawPointInsideVideoContainer(event.rawX, event.rawY)
        ) {
            if (handleMouseEvent(event, activeReceiver)) {
                return true
            }

            when (event.actionMasked) {
                MotionEvent.ACTION_HOVER_MOVE, MotionEvent.ACTION_MOVE -> {
                    sendVideoTouch(event, H264SocketReceiver.POINTER_MOVE, activeReceiver)
                    return true
                }
            }
        }

        return super.dispatchGenericMotionEvent(event)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val activeReceiver = receiver

        if (activeReceiver != null && !isEditingConnectionFields()) {
            if (event.keyCode == KeyEvent.KEYCODE_F11 ||
                event.keyCode == KeyEvent.KEYCODE_F10
            ) {
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                    if (event.keyCode == KeyEvent.KEYCODE_F11) {
                        toggleRemoteFullscreen()
                    } else if (remoteFullscreen) {
                        toggleFilePanel()
                    }
                }
                return true
            }
        }

        if (activeReceiver != null && !isEditingConnectionFields()) {
            if (event.keyCode == KeyEvent.KEYCODE_FORWARD_DEL) {
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                    toggleGameMode()
                }
                return true
            }

            if (handleRemoteKeyEvent(activeReceiver, event)) {
                return true
            }
        }

        return super.dispatchKeyEvent(event)
    }

    override fun onBackPressed() {
        if (receiver != null) {
            stopReceiver()
            setStatus("Disconnected.")
            return
        }

        super.onBackPressed()
    }

    @Deprecated("Deprecated in Android API  Activity result API is sufficient for this legacy project.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != FILE_PICK_REQUEST || resultCode != RESULT_OK) {
            return
        }

        val uri = data?.data ?: return
        val name = queryDisplayName(uri) ?: "mintdesk-file.bin"
        val mimeType = contentResolver.getType(uri)
        receiver?.sendFile(uri, name, mimeType)
        filePanelStatus.text = "Sending $name to PC..."
    }

    override fun onDestroy() {
        stopReceiver()
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && packageManager.canRequestPackageInstalls()) {
            pendingUpdateApk?.let { apk ->
                pendingUpdateApk = null
                installUpdateApk(apk)
            }
        }
    }

    private fun checkForAppUpdate() {
        if (updateInProgress) {
            Toast.makeText(this, "更新操作正在进行，请稍等。", Toast.LENGTH_SHORT).show()
            return
        }
        updateInProgress = true
        checkUpdateButton.isEnabled = false
        setStatus("正在检查更新…")
        Toast.makeText(this, "正在检查 MintDeskClient 更新…", Toast.LENGTH_SHORT).show()

        Thread {
            var connection: HttpURLConnection? = null
            try {
                val manifestUrl = URL("$UPDATE_MANIFEST_URL&t=${System.currentTimeMillis()}")
                connection = (manifestUrl.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 12_000
                    readTimeout = 20_000
                    setRequestProperty("User-Agent", "MintDeskClient/${BuildConfig.VERSION_NAME}")
                    setRequestProperty("Cache-Control", "no-cache")
                    setRequestProperty("Pragma", "no-cache")
                }
                if (connection.responseCode !in 200..299) {
                    error("更新服务器返回 ${connection.responseCode}")
                }
                val manifestText = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val manifest = JSONObject(manifestText)
                val latestCode = manifest.getInt("versionCode")
                val latestName = manifest.getString("versionName")
                val downloadUrl = manifest.getString("downloadUrl")
                val parsedUrl = URL(downloadUrl)
                require(
                    parsedUrl.protocol == "https" &&
                        parsedUrl.host == "github.com" &&
                        parsedUrl.path.startsWith("/mikasasukida/MintDesk/releases/download/")
                ) {
                    "更新地址无效"
                }

                mainHandler.post {
                    updateInProgress = false
                    checkUpdateButton.isEnabled = true
                    if (latestCode <= BuildConfig.VERSION_CODE) {
                        setStatus("当前已是最新版本（${BuildConfig.VERSION_NAME}）。")
                        AlertDialog.Builder(this)
                            .setTitle("检查更新")
                            .setMessage("MintDeskClient ${BuildConfig.VERSION_NAME} 已是最新版本。")
                            .setPositiveButton("知道了", null)
                            .show()
                    } else {
                        AlertDialog.Builder(this)
                            .setTitle("发现新版本 $latestName")
                            .setMessage("当前版本：${BuildConfig.VERSION_NAME}\n是否下载并安装更新？")
                            .setNegativeButton("稍后") { _, _ ->
                                setStatus("已取消更新。")
                            }
                            .setPositiveButton("下载并安装") { _, _ ->
                                downloadAppUpdate(downloadUrl, latestCode, latestName)
                            }
                            .show()
                    }
                }
            } catch (error: Exception) {
                Log.w(TAG, "App update check failed", error)
                mainHandler.post {
                    updateInProgress = false
                    checkUpdateButton.isEnabled = true
                    val message = "检查更新失败：${error.message ?: error.javaClass.simpleName}"
                    setStatus(message)
                    AlertDialog.Builder(this)
                        .setTitle("更新检查失败")
                        .setMessage(message)
                        .setPositiveButton("知道了", null)
                        .show()
                }
            } finally {
                connection?.disconnect()
            }
        }.start()
    }

    private fun downloadAppUpdate(downloadUrl: String, versionCode: Int, versionName: String) {
        if (updateInProgress) return
        updateInProgress = true
        checkUpdateButton.isEnabled = false
        setStatus("正在下载 MintDeskClient $versionName…")

        Thread {
            var connection: HttpURLConnection? = null
            try {
                connection = (URL(downloadUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15_000
                    readTimeout = 30_000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "MintDeskClient/${BuildConfig.VERSION_NAME}")
                    setRequestProperty("Cache-Control", "no-cache")
                    setRequestProperty("Pragma", "no-cache")
                }
                if (connection.responseCode !in 200..299) {
                    error("APK 下载失败，服务器返回 ${connection.responseCode}")
                }

                val updateDirectory = File(cacheDir, "updates").apply { mkdirs() }
                val apk = File(updateDirectory, "MintDeskClient-$versionCode.apk")
                connection.inputStream.use { input ->
                    FileOutputStream(apk).use { output -> input.copyTo(output) }
                }
                require(apk.length() > 0L) { "下载到的 APK 为空" }

                mainHandler.post {
                    updateInProgress = false
                    checkUpdateButton.isEnabled = true
                    setStatus("下载完成，准备安装…")
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()) {
                        pendingUpdateApk = apk
                        setStatus("请允许 MintDeskClient 安装应用，返回后会继续安装。")
                        startActivity(
                            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))
                        )
                    } else {
                        installUpdateApk(apk)
                    }
                }
            } catch (error: Exception) {
                Log.w(TAG, "App update download failed", error)
                mainHandler.post {
                    updateInProgress = false
                    checkUpdateButton.isEnabled = true
                    setStatus("更新下载失败：${error.message ?: error.javaClass.simpleName}")
                }
            } finally {
                connection?.disconnect()
            }
        }.start()
    }

    private fun installUpdateApk(apk: File) {
        try {
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(packageName)
                setSize(apk.length())
            }
            val installer = packageManager.packageInstaller
            val sessionId = installer.createSession(params)
            installer.openSession(sessionId).use { session ->
                FileInputStream(apk).use { input ->
                    session.openWrite("mintdesk-update.apk", 0, apk.length()).use { output ->
                        input.copyTo(output)
                        session.fsync(output)
                    }
                }
                val statusIntent = Intent(this, AppUpdateInstallReceiver::class.java)
                    .setAction(ACTION_UPDATE_INSTALL_STATUS)
                val statusPendingIntent = PendingIntent.getBroadcast(
                    this,
                    sessionId,
                    statusIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                )
                session.commit(statusPendingIntent.intentSender)
            }
            setStatus("正在打开 Android 安装确认…")
        } catch (error: Exception) {
            Log.e(TAG, "Could not start APK installer", error)
            setStatus("无法启动安装：${error.message ?: error.javaClass.simpleName}")
        }
    }

    private fun startReceiver() {
        val targetSurface = surface
        if (targetSurface == null) {
            setStatus("Surface is not ready yet.")
            return
        }

        val host = hostInput.text.toString().trim()
        val port = portInput.text.toString().trim().toIntOrNull()

        if (host.isEmpty() || port == null || port !in 1..65535) {
            setStatus("Enter a valid host and port.")
            return
        }

        saveCurrentDevice(showToast = false)
        updateSavedDeviceUi()

        receiver = H264SocketReceiver(
            context = applicationContext,
            host = host,
            port = port,
            surface = targetSurface,
            onStatus = ::setStatus,
            onVideoSize = { width, height ->
                mainHandler.post {
                    streamVideoWidth = width.toFloat()
                    streamVideoHeight = height.toFloat()
                    adjustVideoLayout()
                    Log.i(TAG, "Using remote video aspect ${width}x$height")
                }
            },
            onFileOffer = ::onFileOffer,
            onStopped = ::onReceiverStopped
        ).also { it.start() }

        connectButton.text = getString(R.string.disconnect)
        Log.i(TAG, "Starting receiver for $host:$port")
        setStatus("Connecting to $host:$port ...")
        enterRemoteMode()
    }

    private fun loadSavedDevice() {
        val preferences = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val host = preferences.getString(PREF_HOST, null)
        val port = preferences.getInt(PREF_PORT, 9000)

        if (!host.isNullOrBlank()) {
            hostInput.setText(host)
            portInput.setText(port.toString())
        }

        updateSavedDeviceUi()
    }

    private fun saveCurrentDevice(showToast: Boolean) {
        val host = hostInput.text.toString().trim()
        val port = portInput.text.toString().trim().toIntOrNull()

        if (host.isEmpty() || port == null || port !in 1..65535) {
            setStatus("Enter a valid host and port before saving.")
            return
        }

        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            .edit()
            .putString(PREF_HOST, host)
            .putInt(PREF_PORT, port)
            .putLong(PREF_LAST_SAVED_AT, System.currentTimeMillis())
            .apply()

        if (showToast) {
            Toast.makeText(this, "Device saved", Toast.LENGTH_SHORT).show()
        }
    }

    private fun updateSavedDeviceUi() {
        val preferences = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val host = preferences.getString(PREF_HOST, null)
        val port = preferences.getInt(PREF_PORT, 9000)

        if (host.isNullOrBlank()) {
            deviceNameText.text = getString(R.string.default_device_name)
            deviceAddressText.text = "No saved host"
            deviceStatusText.text = getString(R.string.device_status_empty)
            deviceConnectButton.isEnabled = false
            deviceCard.alpha = 0.65f
            return
        }

        deviceNameText.text = getString(R.string.default_device_name)
        deviceAddressText.text = "$host:$port"
        deviceStatusText.text = getString(R.string.device_status_saved)
        deviceConnectButton.isEnabled = true
        deviceCard.alpha = 1.0f
    }

    private fun stopReceiver() {
        Log.i(TAG, "Stopping receiver")
        receiver?.stop()
        receiver = null
        videoTouchActive = false
        leftButtonDown = false
        mousePrimaryDown = false
        mouseSecondaryDown = false
        sawMouseButtonPress = false
        longPressSent = false
        cancelRightClick()
        if (::remoteCursorView.isInitialized) {
        remoteCursorView.hideCursor()
        }
        if (::connectButton.isInitialized) {
            connectButton.text = getString(R.string.connect)
        }
        exitRemoteMode()
    }

    private fun startGnsHelloTest() {
        val host = hostInput.text.toString().trim()
        val port = portInput.text.toString().trim().toIntOrNull()

        if (host.isEmpty() || port == null || port !in 1..65535) {
            setStatus("Enter a valid GNS host and port.")
            return
        }

        gnsTestButton.isEnabled = false
        setStatus("GNS connecting to $host:$port ...")

        Thread {
            val result = runCatching { NativeGns.clientHello(host, port) }
                .getOrElse { "GNS failed: ${it.message}" }
            Log.i(TAG, "GNS result:\n$result")
            runOnUiThread {
                statusText.text = result
                gnsTestButton.isEnabled = true
            }
        }.start()
    }

    private fun sendMouseTest() {
        val activeReceiver = receiver
        if (activeReceiver == null) {
            setStatus("Connect before Mouse Test.")
            return
        }

        setStatus("Sending mouse test to center.")
        activeReceiver.sendPointer(H264SocketReceiver.POINTER_MOVE, 0.5f, 0.5f)
        Thread {
            activeReceiver.sendPointer(H264SocketReceiver.POINTER_DOWN, 0.5f, 0.5f)
            Thread.sleep(80)
            activeReceiver.sendPointer(H264SocketReceiver.POINTER_UP, 0.5f, 0.5f)
        }.start()
    }

    private fun setStatus(message: String) {
        Log.i(TAG, "status: $message")
        runOnUiThread {
            statusText.text = message
            if (::filePanel.isInitialized && filePanelVisible &&
                (message.startsWith("File sent") || message.startsWith("File send failed"))
            ) {
                filePanelStatus.text = message
            }
        }
    }

    private fun onReceiverStopped() {
        runOnUiThread {
            receiver = null
            videoTouchActive = false
            connectButton.text = getString(R.string.connect)
            exitRemoteMode()
        }
    }

    private fun enterRemoteMode() {
        hostInput.clearFocus()
        portInput.clearFocus()
        keyboardInput.clearFocus()
        videoContainer.requestFocus()

        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(
            videoContainer.windowToken,
            0
        )

        remoteFullscreen = true
        filePanelVisible = false
        filePanel.visibility = View.GONE
        controlBar.visibility = View.GONE
        devicePanel.visibility = View.GONE
        keyboardInput.visibility = View.GONE
        statusText.visibility = View.GONE
        window.decorView.systemUiVisibility = FULLSCREEN_FLAGS
        applyPointerCapture()
    }

    private fun exitRemoteMode() {
        if (!::controlBar.isInitialized) {
            return
        }

        remoteFullscreen = false
        filePanelVisible = false
        filePanel.visibility = View.GONE
        controlBar.visibility = View.VISIBLE
        devicePanel.visibility = View.VISIBLE
        keyboardInput.visibility = View.VISIBLE
        statusText.visibility = View.VISIBLE
        window.decorView.systemUiVisibility = 0
        releasePointerCapture()
    }

    private fun toggleRemoteFullscreen() {
        remoteFullscreen = !remoteFullscreen
        if (filePanelVisible) {
            filePanelVisible = false
            filePanel.visibility = View.GONE
        }

        controlBar.visibility = if (remoteFullscreen) View.GONE else View.VISIBLE
        statusText.visibility = if (remoteFullscreen) View.GONE else View.VISIBLE
        keyboardInput.visibility = View.GONE
        window.decorView.systemUiVisibility = if (remoteFullscreen) FULLSCREEN_FLAGS else 0

        if (remoteFullscreen) {
            videoContainer.requestFocus()
            applyPointerCapture()
            setStatus("Fullscreen. F10: files, F11: exit fullscreen.")
        } else {
            releasePointerCapture()
            setStatus("Windowed remote mode. F11: fullscreen.")
        }
    }

    private fun toggleFilePanel() {
        if (filePanelVisible) {
            hideFilePanel()
        } else {
            historyExpanded = false
            historyFileCount = 0
            historyFilesScroll.visibility = View.GONE
            fileListContainer.removeAllViews()
            historyListContainer.removeAllViews()
            filePanelStatus.text = "选择文件发送到电脑，或下载电脑发来的文件。"
            updateHistoryToggleLabel()
            filePanelVisible = true
            filePanel.visibility = View.VISIBLE
            refreshFileList()
        }
    }

    private fun chooseFileForPc() {
        if (receiver == null) {
            setStatus("Connect before sending a file.")
            return
        }

        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        startActivityForResult(intent, FILE_PICK_REQUEST)
    }

    private fun queryDisplayName(uri: Uri): String? {
        contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                return cursor.getString(cursor.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME))
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }

    private fun hideFilePanel() {
        filePanelVisible = false
        filePanel.visibility = View.GONE
        videoContainer.requestFocus()
    }

    private data class RemoteFile(
        val name: String,
        val mimeType: String,
        val uri: Uri
    )

    private fun onFileOffer(name: String, size: Long) {
        runOnUiThread {
            pendingRemoteFiles[name] = size
            if (filePanelVisible) {
                refreshFileList()
            } else {
                setStatus("File ready to download: $name")
            }
        }
    }

    private fun refreshFileList() {
        filePanelStatus.text = "正在读取文件…"
        Thread {
            val files = queryReceivedFiles()
            val pending = pendingRemoteFiles.toMap()
            runOnUiThread {
                if (!filePanelVisible) return@runOnUiThread
                renderFileList(files, pending)
            }
        }.start()
    }

    private fun queryReceivedFiles(): List<RemoteFile> {
        val result = mutableListOf<RemoteFile>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val projection = arrayOf(
                MediaStore.Downloads._ID,
                MediaStore.Downloads.DISPLAY_NAME,
                MediaStore.Downloads.MIME_TYPE
            )
            val selection = "${MediaStore.Downloads.RELATIVE_PATH}=?"
            val selectionArgs = arrayOf("${Environment.DIRECTORY_DOWNLOADS}/MintDesk/")
            contentResolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                "${MediaStore.Downloads.DATE_ADDED} DESC"
            )?.use { cursor ->
                val idIndex = cursor.getColumnIndexOrThrow(MediaStore.Downloads._ID)
                val nameIndex = cursor.getColumnIndexOrThrow(MediaStore.Downloads.DISPLAY_NAME)
                val mimeIndex = cursor.getColumnIndexOrThrow(MediaStore.Downloads.MIME_TYPE)
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idIndex)
                    val name = cursor.getString(nameIndex) ?: "Unnamed file"
                    val mime = cursor.getString(mimeIndex) ?: "application/octet-stream"
                    result += RemoteFile(
                        name,
                        mime,
                        ContentUris.withAppendedId(
                            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                            id
                        )
                    )
                }
            }
        }

        if (result.isEmpty()) {
            val fallbackDir = File(
                getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS),
                "MintDesk"
            )
            fallbackDir.listFiles()
                ?.sortedByDescending { it.lastModified() }
                ?.forEach { file ->
                    result += RemoteFile(
                        file.name,
                        mimeTypeForName(file.name),
                        Uri.fromFile(file)
                    )
                }
        }
        return result
    }

    private fun renderFileList(files: List<RemoteFile>, pending: Map<String, Long>) {
        fileListContainer.removeAllViews()
        historyListContainer.removeAllViews()
        historyFileCount = files.size
        filePanelStatus.text = "待下载 ${pending.size} 项 · 历史传输 ${files.size} 项"
        updateHistoryToggleLabel()

        if (pending.isEmpty()) {
            fileListContainer.addView(TextView(this).apply {
                text = "暂无电脑发来的待下载文件。"
                setTextColor(android.graphics.Color.LTGRAY)
                textSize = 14f
                setPadding(12, 14, 12, 14)
            })
        }

        pending.forEach { (name, size) ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(14, 10, 10, 10)
                setBackgroundColor(android.graphics.Color.rgb(43, 49, 58))
            }
            val label = TextView(this).apply {
                text = "$name\n${formatBytes(size)} · 等待下载"
                setTextColor(android.graphics.Color.WHITE)
                textSize = 14f
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val download = Button(this).apply {
                text = "下载"
                setOnClickListener {
                    pendingRemoteFiles.remove(name)
                    receiver?.requestFile(name)
                    filePanelStatus.text = "正在下载 $name…"
                    refreshFileList()
                }
            }
            row.addView(label)
            row.addView(download, LinearLayout.LayoutParams(84, 44))
            fileListContainer.addView(row, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, 8) })
        }

        if (files.isEmpty()) {
            historyListContainer.addView(TextView(this).apply {
                text = "暂无已接收文件。"
                setTextColor(android.graphics.Color.LTGRAY)
                textSize = 14f
                setPadding(12, 14, 12, 14)
            })
        }

        files.forEach { file ->
            val row = TextView(this).apply {
                text = "${file.name}\n${file.mimeType}"
                setTextColor(android.graphics.Color.WHITE)
                textSize = 15f
                setPadding(14, 12, 14, 12)
                setBackgroundColor(android.graphics.Color.rgb(33, 38, 45))
                isClickable = true
                setOnClickListener { openReceivedFile(file) }
            }
            val params = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            params.setMargins(0, 0, 0, 8)
            historyListContainer.addView(row, params)
        }
    }

    private fun setHistoryExpanded(expanded: Boolean) {
        historyExpanded = expanded
        historyFilesScroll.visibility = if (expanded) View.VISIBLE else View.GONE
        updateHistoryToggleLabel()
    }

    private fun updateHistoryToggleLabel() {
        if (!::historyToggleButton.isInitialized) return
        val action = if (historyExpanded) "收起" else "展开"
        historyToggleButton.text = "历史传输（$historyFileCount）$action"
    }

    private fun formatBytes(size: Long): String {
        if (size < 1024) return "$size B"
        if (size < 1024 * 1024) return "${size / 1024} KB"
        if (size < 1024 * 1024 * 1024) return "${size / (1024 * 1024)} MB"
        return "${size / (1024 * 1024 * 1024)} GB"
    }

    private fun openReceivedFile(file: RemoteFile) {
        if (file.uri.scheme == "file") {
            Toast.makeText(this, "This file is not publicly shareable yet.", Toast.LENGTH_SHORT).show()
            return
        }

        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(file.uri, file.mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { startActivity(intent) }
            .onFailure {
                Toast.makeText(this, "No app can open ${file.name}", Toast.LENGTH_SHORT).show()
            }
    }

    private fun mimeTypeForName(name: String): String {
        val lower = name.lowercase()
        return when {
            lower.endsWith(".png") -> "image/png"
            lower.endsWith(".jpg") || lower.endsWith(".jpeg") -> "image/jpeg"
            lower.endsWith(".gif") -> "image/gif"
            lower.endsWith(".txt") -> "text/plain"
            lower.endsWith(".pdf") -> "application/pdf"
            lower.endsWith(".zip") -> "application/zip"
            else -> "application/octet-stream"
        }
    }

    private fun updateGameModeUi() {
        gameModeButton.text = getString(
            if (gameModeEnabled) {
                R.string.game_mode_on
            } else {
                R.string.game_mode_off
            }
        )
    }

    private fun toggleGameMode() {
        gameModeEnabled = !gameModeEnabled
        hasLastGameMouse = false
        updateGameModeUi()

        if (receiver != null) {
            if (gameModeEnabled) {
                applyPointerCapture()
            } else {
                releasePointerCapture()
            }
        }

        Toast.makeText(
            this,
            if (gameModeEnabled) "Game Mode On" else "Game Mode Off",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun applyPointerCapture() {
        if (!gameModeEnabled || receiver == null) {
            releasePointerCapture()
            return
        }

        hasLastGameMouse = false
        videoContainer.requestFocus()
        videoContainer.requestPointerCapture()
        remoteCursorView.hideCursor()
    }

    private fun releasePointerCapture() {
        hasLastGameMouse = false
        if (::videoContainer.isInitialized && videoContainer.hasPointerCapture()) {
            videoContainer.releasePointerCapture()
        }
    }

    private fun sendVideoTouch(
        event: MotionEvent,
        action: Int,
        activeReceiver: H264SocketReceiver
    ) {
        val surfaceLocation = IntArray(2)
        videoContainer.getLocationOnScreen(surfaceLocation)
        val localX = event.rawX - surfaceLocation[0]
        val localY = event.rawY - surfaceLocation[1]
        val mapped = mapTouchToVideo(
            localX,
            localY,
            videoContainer.width,
            videoContainer.height
        ) ?: return

        setStatus("Input ${"%.3f".format(mapped.first)}, ${"%.3f".format(mapped.second)}")
        Log.d(
            TAG,
            "dispatch touch action=$action local=$localX,$localY mapped=${mapped.first},${mapped.second}"
        )
        activeReceiver.sendPointer(action, mapped.first, mapped.second)
    }

    private fun handleMouseEvent(
        event: MotionEvent,
        activeReceiver: H264SocketReceiver
    ): Boolean {
        if (!isRawPointInsideVideoContainer(event.rawX, event.rawY)) {
            return false
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_HOVER_MOVE, MotionEvent.ACTION_MOVE -> {
                sendDirectMouse(event, H264SocketReceiver.POINTER_MOVE, activeReceiver)
                return true
            }
            MotionEvent.ACTION_SCROLL -> {
                val scroll = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
                if (scroll != 0f) {
                    val mapped = mapRawPointToVideo(event.rawX, event.rawY) ?: return true
                    val delta = (scroll * WHEEL_DELTA).toInt()
                        .coerceIn(-WHEEL_DELTA * 8, WHEEL_DELTA * 8)
                    activeReceiver.sendWheel(delta, mapped.first, mapped.second)
                    setStatus("Mouse wheel $delta")
                }
                return true
            }
            MotionEvent.ACTION_BUTTON_PRESS -> {
                val action = when (event.actionButton) {
                    MotionEvent.BUTTON_PRIMARY -> H264SocketReceiver.POINTER_DOWN
                    MotionEvent.BUTTON_SECONDARY -> H264SocketReceiver.POINTER_RIGHT_DOWN
                    else -> 0
                }
                if (action != 0) {
                    sawMouseButtonPress = true
                    if (action == H264SocketReceiver.POINTER_DOWN) {
                        if (mousePrimaryDown) return true
                        mousePrimaryDown = true
                    } else if (action == H264SocketReceiver.POINTER_RIGHT_DOWN) {
                        if (mouseSecondaryDown) return true
                        mouseSecondaryDown = true
                    }
                    sendDirectMouse(event, action, activeReceiver)
                    return true
                }
            }
            MotionEvent.ACTION_BUTTON_RELEASE -> {
                val action = when (event.actionButton) {
                    MotionEvent.BUTTON_PRIMARY -> H264SocketReceiver.POINTER_UP
                    MotionEvent.BUTTON_SECONDARY -> H264SocketReceiver.POINTER_RIGHT_UP
                    else -> 0
                }
                if (action != 0) {
                    sawMouseButtonPress = true
                    if (action == H264SocketReceiver.POINTER_UP) {
                        if (!mousePrimaryDown) return true
                        mousePrimaryDown = false
                    } else if (action == H264SocketReceiver.POINTER_RIGHT_UP) {
                        if (!mouseSecondaryDown) return true
                        mouseSecondaryDown = false
                    }
                    sendDirectMouse(event, action, activeReceiver)
                    return true
                }
            }
            MotionEvent.ACTION_DOWN -> {
                if (sawMouseButtonPress) {
                    return true
                }
                val action = if ((event.buttonState and MotionEvent.BUTTON_SECONDARY) != 0) {
                    H264SocketReceiver.POINTER_RIGHT_DOWN
                } else {
                    H264SocketReceiver.POINTER_DOWN
                }
                if (action == H264SocketReceiver.POINTER_DOWN) {
                    if (mousePrimaryDown) return true
                    mousePrimaryDown = true
                } else if (action == H264SocketReceiver.POINTER_RIGHT_DOWN) {
                    if (mouseSecondaryDown) return true
                    mouseSecondaryDown = true
                }
                sendDirectMouse(event, action, activeReceiver)
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (sawMouseButtonPress) {
                    sawMouseButtonPress = false
                    return true
                }
                val action = when {
                    mouseSecondaryDown -> H264SocketReceiver.POINTER_RIGHT_UP
                    mousePrimaryDown -> H264SocketReceiver.POINTER_UP
                    else -> H264SocketReceiver.POINTER_UP
                }
                if (action == H264SocketReceiver.POINTER_UP) {
                    mousePrimaryDown = false
                } else if (action == H264SocketReceiver.POINTER_RIGHT_UP) {
                    mouseSecondaryDown = false
                }
                sendDirectMouse(event, action, activeReceiver)
                return true
            }
        }

        return false
    }

    private fun handleGameMouseEvent(
        event: MotionEvent,
        activeReceiver: H264SocketReceiver
    ): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_HOVER_MOVE, MotionEvent.ACTION_MOVE -> {
                var dx = event.getAxisValue(MotionEvent.AXIS_RELATIVE_X)
                var dy = event.getAxisValue(MotionEvent.AXIS_RELATIVE_Y)

                if (dx == 0f && dy == 0f) {
                    if (hasLastGameMouse) {
                        dx = event.x - lastGameMouseX
                        dy = event.y - lastGameMouseY
                    }
                    lastGameMouseX = event.x
                    lastGameMouseY = event.y
                    hasLastGameMouse = true
                }

                if (dx != 0f || dy != 0f) {
                    activeReceiver.sendRelativeMouse(
                        dx * GAME_MOUSE_SENSITIVITY,
                        dy * GAME_MOUSE_SENSITIVITY
                    )
                }
                return true
            }
            MotionEvent.ACTION_SCROLL -> {
                val scroll = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
                if (scroll != 0f) {
                    val delta = (scroll * WHEEL_DELTA).toInt()
                        .coerceIn(-WHEEL_DELTA * 8, WHEEL_DELTA * 8)
                    activeReceiver.sendWheel(delta, 0.5f, 0.5f)
                }
                return true
            }
            MotionEvent.ACTION_DOWN -> {
                hasLastGameMouse = false
                val action = if ((event.buttonState and MotionEvent.BUTTON_SECONDARY) != 0) {
                    H264SocketReceiver.POINTER_RIGHT_DOWN
                } else {
                    H264SocketReceiver.POINTER_DOWN
                }
                if (action == H264SocketReceiver.POINTER_RIGHT_DOWN) {
                    mouseSecondaryDown = true
                } else {
                    mousePrimaryDown = true
                }
                activeReceiver.sendMouseButton(action)
                return true
            }
            MotionEvent.ACTION_UP -> {
                val action = if (mouseSecondaryDown) {
                    H264SocketReceiver.POINTER_RIGHT_UP
                } else {
                    H264SocketReceiver.POINTER_UP
                }
                mousePrimaryDown = false
                mouseSecondaryDown = false
                hasLastGameMouse = false
                activeReceiver.sendMouseButton(action)
                return true
            }
            MotionEvent.ACTION_BUTTON_PRESS -> {
                val action = when (event.actionButton) {
                    MotionEvent.BUTTON_PRIMARY -> H264SocketReceiver.POINTER_DOWN
                    MotionEvent.BUTTON_SECONDARY -> H264SocketReceiver.POINTER_RIGHT_DOWN
                    else -> 0
                }
                if (action != 0) {
                    if (action == H264SocketReceiver.POINTER_DOWN) {
                        mousePrimaryDown = true
                    } else if (action == H264SocketReceiver.POINTER_RIGHT_DOWN) {
                        mouseSecondaryDown = true
                    }
                    activeReceiver.sendMouseButton(action)
                    return true
                }
            }
            MotionEvent.ACTION_BUTTON_RELEASE -> {
                val action = when (event.actionButton) {
                    MotionEvent.BUTTON_PRIMARY -> H264SocketReceiver.POINTER_UP
                    MotionEvent.BUTTON_SECONDARY -> H264SocketReceiver.POINTER_RIGHT_UP
                    else -> 0
                }
                if (action != 0) {
                    if (action == H264SocketReceiver.POINTER_UP) {
                        mousePrimaryDown = false
                    } else if (action == H264SocketReceiver.POINTER_RIGHT_UP) {
                        mouseSecondaryDown = false
                    }
                    activeReceiver.sendMouseButton(action)
                    return true
                }
            }
        }

        return false
    }

    private fun handleGameTouchEvent(
        event: MotionEvent,
        activeReceiver: H264SocketReceiver
    ): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                videoTouchActive = isRawPointInsideVideoContainer(event.rawX, event.rawY)
                if (!videoTouchActive) {
                    return false
                }
                touchDownX = event.rawX
                touchDownY = event.rawY
                lastTouchX = event.rawX
                lastTouchY = event.rawY
                touchMoved = false
                cancelRightClick()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!videoTouchActive) {
                    return false
                }

                val dx = event.rawX - lastTouchX
                val dy = event.rawY - lastTouchY
                val totalDx = event.rawX - touchDownX
                val totalDy = event.rawY - touchDownY
                if (kotlin.math.hypot(totalDx, totalDy) > TOUCH_TAP_SLOP_PX) {
                    touchMoved = true
                }
                lastTouchX = event.rawX
                lastTouchY = event.rawY

                if (dx != 0f || dy != 0f) {
                    activeReceiver.sendRelativeMouse(
                        dx * GAME_TOUCH_SENSITIVITY,
                        dy * GAME_TOUCH_SENSITIVITY
                    )
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (!videoTouchActive) {
                    return false
                }

                if (!touchMoved) {
                    activeReceiver.sendMouseButton(H264SocketReceiver.POINTER_DOWN)
                    activeReceiver.sendMouseButton(H264SocketReceiver.POINTER_UP)
                }
                videoTouchActive = false
                touchMoved = false
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                videoTouchActive = false
                touchMoved = false
                return true
            }
        }

        return false
    }

    private fun sendDirectMouse(
        event: MotionEvent,
        action: Int,
        activeReceiver: H264SocketReceiver
    ) {
        val mapped = mapRawPointToVideo(event.rawX, event.rawY) ?: return
        remotePointerX = mapped.first
        remotePointerY = mapped.second
        updateRemoteCursor(event.rawX, event.rawY)
        activeReceiver.sendPointer(action, mapped.first, mapped.second)
    }

    private fun sendDirectTouch(
        event: MotionEvent,
        action: Int,
        activeReceiver: H264SocketReceiver
    ) {
        val mapped = mapRawPointToVideo(event.rawX, event.rawY) ?: return

        remotePointerX = mapped.first
        remotePointerY = mapped.second

        updateRemoteCursor(event.rawX, event.rawY)

        val actionName = when (action) {
            H264SocketReceiver.POINTER_DOWN -> "down"
            H264SocketReceiver.POINTER_UP -> "up"
            H264SocketReceiver.POINTER_MOVE -> "move"
            else -> "unknown"
        }
        setStatus(
            "Direct $actionName ${"%.3f".format(mapped.first)}, ${"%.3f".format(mapped.second)}"
        )
        activeReceiver.sendPointer(action, mapped.first, mapped.second)
    }

    private fun updateRemoteCursor(rawX: Float, rawY: Float) {
        remoteCursorView.hideCursor()
    }

    private fun scheduleRightClick(rawX: Float, rawY: Float, activeReceiver: H264SocketReceiver) {
        cancelRightClick()
        longPressRunnable = Runnable {
            if (!videoTouchActive || touchMoved || leftButtonDown) {
                return@Runnable
            }

            val mapped = mapRawPointToVideo(rawX, rawY) ?: return@Runnable
            remotePointerX = mapped.first
            remotePointerY = mapped.second
            longPressSent = true
            activeReceiver.sendPointer(
                H264SocketReceiver.POINTER_MOVE,
                mapped.first,
                mapped.second
            )
            activeReceiver.sendPointer(
                H264SocketReceiver.POINTER_RIGHT_DOWN,
                mapped.first,
                mapped.second
            )
            activeReceiver.sendPointer(
                H264SocketReceiver.POINTER_RIGHT_UP,
                mapped.first,
                mapped.second
            )
            setStatus("Right click ${"%.3f".format(mapped.first)}, ${"%.3f".format(mapped.second)}")
        }
        mainHandler.postDelayed(longPressRunnable!!, LONG_PRESS_MS)
    }

    private fun cancelRightClick() {
        longPressRunnable?.let(mainHandler::removeCallbacks)
        longPressRunnable = null
    }

    private fun handleTwoFingerScroll(
        event: MotionEvent,
        activeReceiver: H264SocketReceiver
    ): Boolean {
        val midRawX = (event.getRawXCompat(0) + event.getRawXCompat(1)) / 2f
        val midRawY = (event.getRawYCompat(0) + event.getRawYCompat(1)) / 2f

        if (!isRawPointInsideVideoContainer(midRawX, midRawY)) {
            return false
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_DOWN -> {
                videoTouchActive = false
                leftButtonDown = false
                cancelRightClick()
                lastScrollY = midRawY
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dy = midRawY - lastScrollY
                if (kotlin.math.abs(dy) >= SCROLL_STEP_PX) {
                    val mapped = mapRawPointToVideo(midRawX, midRawY) ?: return true
                    val steps = (dy / SCROLL_STEP_PX).toInt()
                    val delta = (-steps * WHEEL_DELTA).coerceIn(-WHEEL_DELTA * 8, WHEEL_DELTA * 8)
                    lastScrollY = midRawY
                    activeReceiver.sendWheel(delta, mapped.first, mapped.second)
                    setStatus("Wheel $delta")
                }
                return true
            }
            MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                lastScrollY = 0f
                return true
            }
        }

        return true
    }

    private fun sendTouchpadMove(
        dx: Float,
        dy: Float,
        activeReceiver: H264SocketReceiver
    ) {
        val width = videoContainer.width.takeIf { it > 0 } ?: return
        val height = videoContainer.height.takeIf { it > 0 } ?: return

        remotePointerX = (remotePointerX + dx / width * TOUCHPAD_SENSITIVITY).coerceIn(0f, 1f)
        remotePointerY = (remotePointerY + dy / height * TOUCHPAD_SENSITIVITY).coerceIn(0f, 1f)

        remoteCursorView.updatePosition(
            remotePointerX * width,
            remotePointerY * height
        )
        setStatus("Touchpad ${"%.3f".format(remotePointerX)}, ${"%.3f".format(remotePointerY)}")
        activeReceiver.sendPointer(
            H264SocketReceiver.POINTER_MOVE,
            remotePointerX,
            remotePointerY
        )
    }

    private fun isRawPointInsideVideoContainer(rawX: Float, rawY: Float): Boolean {
        if (!::videoView.isInitialized ||
            videoView.width <= 0 ||
            videoView.height <= 0
        ) {
            return false
        }

        val videoLocation = IntArray(2)
        videoView.getLocationOnScreen(videoLocation)
        return rawX >= videoLocation[0] &&
            rawY >= videoLocation[1] &&
            rawX <= videoLocation[0] + videoView.width &&
            rawY <= videoLocation[1] + videoView.height
    }

    private fun isRawPointInsideView(view: View, rawX: Float, rawY: Float): Boolean {
        if (view.visibility != View.VISIBLE || view.width <= 0 || view.height <= 0) {
            return false
        }
        val location = IntArray(2)
        view.getLocationOnScreen(location)
        return rawX >= location[0] &&
            rawY >= location[1] &&
            rawX <= location[0] + view.width &&
            rawY <= location[1] + view.height
    }

    private fun isMouseLikeEvent(event: MotionEvent): Boolean {
        return event.isFromSource(InputDevice.SOURCE_MOUSE) ||
            event.isFromSource(InputDevice.SOURCE_MOUSE_RELATIVE) ||
            event.isFromSource(InputDevice.SOURCE_TOUCHPAD) ||
            event.isFromSource(InputDevice.SOURCE_STYLUS)
    }

    private fun mapTouchToVideo(
        touchX: Float,
        touchY: Float,
        viewWidth: Int,
        viewHeight: Int
    ): Pair<Float, Float>? {
        if (viewWidth <= 0 || viewHeight <= 0) return null

        val scale = minOf(
            viewWidth.toFloat() / streamVideoWidth,
            viewHeight.toFloat() / streamVideoHeight
        )
        val videoWidthOnScreen = streamVideoWidth * scale
        val videoHeightOnScreen = streamVideoHeight * scale
        val offsetX = (viewWidth - videoWidthOnScreen) / 2f
        val offsetY = (viewHeight - videoHeightOnScreen) / 2f

        val videoX = touchX - offsetX
        val videoY = touchY - offsetY

        if (videoX < 0f ||
            videoY < 0f ||
            videoX > videoWidthOnScreen ||
            videoY > videoHeightOnScreen
        ) {
            return null
        }

        return Pair(
            (videoX / videoWidthOnScreen).coerceIn(0f, 1f),
            (videoY / videoHeightOnScreen).coerceIn(0f, 1f)
        )
    }

    private fun showRemoteKeyboard() {
        if (receiver == null) {
            setStatus("Connect before Keyboard.")
            return
        }

        keyboardInput.requestFocus()
        val inputMethodManager = getSystemService(InputMethodManager::class.java)
        inputMethodManager?.showSoftInput(keyboardInput, InputMethodManager.SHOW_IMPLICIT)
        setStatus("Keyboard ready.")
    }

    private fun isEditingConnectionFields(): Boolean {
        return hostInput.hasFocus() || portInput.hasFocus()
    }

    private fun handleRemoteKeyEvent(
        activeReceiver: H264SocketReceiver,
        event: KeyEvent
    ): Boolean {
        if (event.action == KeyEvent.ACTION_UP && unicodeSymbolKeys.remove(event.keyCode)) {
            return true
        }

        if (event.action == KeyEvent.ACTION_DOWN &&
            !event.isCtrlPressed && !event.isAltPressed && !event.isMetaPressed
        ) {
            val unicode = event.unicodeChar
            if (unicode > 0 && !Character.isISOControl(unicode) &&
                !Character.isWhitespace(unicode) && !Character.isSpaceChar(unicode) &&
                !Character.isLetterOrDigit(unicode)
            ) {
                unicodeSymbolKeys.add(event.keyCode)
                activeReceiver.sendText(unicode)
                Log.d(TAG, "Sent keyboard symbol U+${unicode.toString(16).uppercase()} from key ${event.keyCode}")
                return true
            }
        }

        val virtualKey = androidKeyToWindowsVirtualKey(event.keyCode)

        if (virtualKey == 0) {
            return false
        }

        when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                activeReceiver.sendKeyEvent(
                    if (event.repeatCount == 0) {
                        H264SocketReceiver.KEY_ACTION_DOWN
                    } else {
                        H264SocketReceiver.KEY_ACTION_PRESS
                    },
                    virtualKey
                )
                return true
            }
            KeyEvent.ACTION_UP -> {
                activeReceiver.sendKeyEvent(
                    H264SocketReceiver.KEY_ACTION_UP,
                    virtualKey
                )
                return true
            }
        }

        return false
    }

    private fun androidKeyToWindowsVirtualKey(keyCode: Int): Int {
        if (keyCode in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z) {
            return VK_A + (keyCode - KeyEvent.KEYCODE_A)
        }

        if (keyCode in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9) {
            return VK_0 + (keyCode - KeyEvent.KEYCODE_0)
        }

        return when (keyCode) {
            KeyEvent.KEYCODE_DEL -> VK_BACK
            KeyEvent.KEYCODE_ENTER -> VK_RETURN
            KeyEvent.KEYCODE_TAB -> VK_TAB
            KeyEvent.KEYCODE_ESCAPE -> VK_ESCAPE
            KeyEvent.KEYCODE_SHIFT_LEFT -> VK_LSHIFT
            KeyEvent.KEYCODE_SHIFT_RIGHT -> VK_RSHIFT
            KeyEvent.KEYCODE_CTRL_LEFT -> VK_LCONTROL
            KeyEvent.KEYCODE_CTRL_RIGHT -> VK_RCONTROL
            KeyEvent.KEYCODE_ALT_LEFT -> VK_LMENU
            KeyEvent.KEYCODE_ALT_RIGHT -> VK_RMENU
            KeyEvent.KEYCODE_META_LEFT -> VK_LWIN
            KeyEvent.KEYCODE_META_RIGHT -> VK_RWIN
            KeyEvent.KEYCODE_FORWARD_DEL -> VK_DELETE
            KeyEvent.KEYCODE_DPAD_LEFT -> VK_LEFT
            KeyEvent.KEYCODE_DPAD_UP -> VK_UP
            KeyEvent.KEYCODE_DPAD_RIGHT -> VK_RIGHT
            KeyEvent.KEYCODE_DPAD_DOWN -> VK_DOWN
            KeyEvent.KEYCODE_MOVE_HOME -> VK_HOME
            KeyEvent.KEYCODE_MOVE_END -> VK_END
            KeyEvent.KEYCODE_PAGE_UP -> VK_PRIOR
            KeyEvent.KEYCODE_PAGE_DOWN -> VK_NEXT
            KeyEvent.KEYCODE_INSERT -> VK_INSERT
            KeyEvent.KEYCODE_SPACE -> VK_SPACE
            KeyEvent.KEYCODE_F1 -> VK_F1
            KeyEvent.KEYCODE_F2 -> VK_F2
            KeyEvent.KEYCODE_F3 -> VK_F3
            KeyEvent.KEYCODE_F4 -> VK_F4
            KeyEvent.KEYCODE_F5 -> VK_F5
            KeyEvent.KEYCODE_F6 -> VK_F6
            KeyEvent.KEYCODE_F7 -> VK_F7
            KeyEvent.KEYCODE_F8 -> VK_F8
            KeyEvent.KEYCODE_F9 -> VK_F9
            KeyEvent.KEYCODE_F10 -> VK_F10
            KeyEvent.KEYCODE_F11 -> VK_F11
            KeyEvent.KEYCODE_F12 -> VK_F12
            KeyEvent.KEYCODE_MINUS -> VK_OEM_MINUS
            KeyEvent.KEYCODE_EQUALS -> VK_OEM_PLUS
            KeyEvent.KEYCODE_LEFT_BRACKET -> VK_OEM_4
            KeyEvent.KEYCODE_RIGHT_BRACKET -> VK_OEM_6
            KeyEvent.KEYCODE_BACKSLASH -> VK_OEM_5
            KeyEvent.KEYCODE_SEMICOLON -> VK_OEM_1
            KeyEvent.KEYCODE_APOSTROPHE -> VK_OEM_7
            KeyEvent.KEYCODE_COMMA -> VK_OEM_COMMA
            KeyEvent.KEYCODE_PERIOD -> VK_OEM_PERIOD
            KeyEvent.KEYCODE_SLASH -> VK_OEM_2
            KeyEvent.KEYCODE_GRAVE -> VK_OEM_3
            else -> 0
        }
    }

    private fun sendRemoteText(text: String) {
        val activeReceiver = receiver ?: return
        var index = 0

        while (index < text.length) {
            val codePoint = text.codePointAt(index)
            when (codePoint) {
                '\n'.code -> activeReceiver.sendKey(VK_RETURN)
                '\t'.code -> activeReceiver.sendKey(VK_TAB)
                else -> activeReceiver.sendText(codePoint)
            }
            index += Character.charCount(codePoint)
        }
    }

    private fun MotionEvent.getRawXCompat(pointerIndex: Int): Float {
        return rawX + getX(pointerIndex) - getX(0)
    }

    private fun MotionEvent.getRawYCompat(pointerIndex: Int): Float {
        return rawY + getY(pointerIndex) - getY(0)
    }

    private fun mapRawPointToVideo(rawX: Float, rawY: Float): Pair<Float, Float>? {
        if (!::videoView.isInitialized || videoView.width <= 0 || videoView.height <= 0) {
            return null
        }

        val videoLocation = IntArray(2)
        videoView.getLocationOnScreen(videoLocation)
        val localX = rawX - videoLocation[0]
        val localY = rawY - videoLocation[1]

        if (localX < 0f ||
            localY < 0f ||
            localX > videoView.width ||
            localY > videoView.height
        ) {
            return null
        }

        return Pair(
            (localX / videoView.width).coerceIn(0f, 1f),
            (localY / videoView.height).coerceIn(0f, 1f)
        )
    }

    private fun adjustVideoLayout() {
        if (!::videoContainer.isInitialized || !::videoView.isInitialized) return

        val containerWidth = videoContainer.width
        val containerHeight = videoContainer.height

        if (containerWidth <= 0 || containerHeight <= 0) return

        val scale = minOf(
            containerWidth.toFloat() / streamVideoWidth,
            containerHeight.toFloat() / streamVideoHeight
        )
        val targetWidth = (streamVideoWidth * scale).toInt().coerceAtLeast(1)
        val targetHeight = (streamVideoHeight * scale).toInt().coerceAtLeast(1)
        val params = videoView.layoutParams as FrameLayout.LayoutParams

        if (params.width == targetWidth && params.height == targetHeight) {
            return
        }

        params.width = targetWidth
        params.height = targetHeight
        params.gravity = android.view.Gravity.CENTER
        videoView.layoutParams = params
        Log.i(TAG, "Video layout ${targetWidth}x$targetHeight in ${containerWidth}x$containerHeight")
    }

    companion object {
        private const val TAG = "MintDeskActivity"
        private const val PREFS_NAME = "mintdesk_devices"
        private const val UPDATE_MANIFEST_URL = "https://github.com/mikasasukida/MintDesk/releases/latest/download/android-latest.json"
        private const val ACTION_UPDATE_INSTALL_STATUS = "com.mintdesk.client.UPDATE_INSTALL_STATUS"
        private const val PREF_HOST = "host"
        private const val PREF_PORT = "port"
        private const val PREF_LAST_SAVED_AT = "last_saved_at"
        private const val FILE_PICK_REQUEST = 4102
        private const val VIDEO_WIDTH = 2560f
        private const val VIDEO_HEIGHT = 1600f
        private const val TOUCHPAD_SENSITIVITY = 1.35f
        private const val TOUCH_TAP_SLOP_PX = 12f
        private const val LONG_PRESS_MS = 550L
        private const val SCROLL_STEP_PX = 24f
        private const val WHEEL_DELTA = 120
        private const val GAME_MOUSE_SENSITIVITY = 1.35f
        private const val GAME_TOUCH_SENSITIVITY = 1.15f
        private const val VK_BACK = 0x08
        private const val VK_TAB = 0x09
        private const val VK_RETURN = 0x0D
        private const val VK_SPACE = 0x20
        private const val VK_ESCAPE = 0x1B
        private const val VK_PRIOR = 0x21
        private const val VK_NEXT = 0x22
        private const val VK_END = 0x23
        private const val VK_HOME = 0x24
        private const val VK_LEFT = 0x25
        private const val VK_UP = 0x26
        private const val VK_RIGHT = 0x27
        private const val VK_DOWN = 0x28
        private const val VK_INSERT = 0x2D
        private const val VK_DELETE = 0x2E
        private const val VK_LWIN = 0x5B
        private const val VK_RWIN = 0x5C
        private const val VK_LSHIFT = 0xA0
        private const val VK_RSHIFT = 0xA1
        private const val VK_LCONTROL = 0xA2
        private const val VK_RCONTROL = 0xA3
        private const val VK_LMENU = 0xA4
        private const val VK_RMENU = 0xA5
        private const val VK_F1 = 0x70
        private const val VK_F2 = 0x71
        private const val VK_F3 = 0x72
        private const val VK_F4 = 0x73
        private const val VK_F5 = 0x74
        private const val VK_F6 = 0x75
        private const val VK_F7 = 0x76
        private const val VK_F8 = 0x77
        private const val VK_F9 = 0x78
        private const val VK_F10 = 0x79
        private const val VK_F11 = 0x7A
        private const val VK_F12 = 0x7B
        private const val VK_0 = 0x30
        private const val VK_A = 0x41
        private const val VK_OEM_1 = 0xBA
        private const val VK_OEM_PLUS = 0xBB
        private const val VK_OEM_COMMA = 0xBC
        private const val VK_OEM_MINUS = 0xBD
        private const val VK_OEM_PERIOD = 0xBE
        private const val VK_OEM_2 = 0xBF
        private const val VK_OEM_3 = 0xC0
        private const val VK_OEM_4 = 0xDB
        private const val VK_OEM_5 = 0xDC
        private const val VK_OEM_6 = 0xDD
        private const val VK_OEM_7 = 0xDE
        private const val FULLSCREEN_FLAGS =
            View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
    }
}
