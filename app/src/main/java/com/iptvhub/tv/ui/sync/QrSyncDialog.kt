package com.iptvhub.tv.ui.sync

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.View
import android.view.Window
import android.widget.Toast
import com.iptvhub.tv.R
import com.iptvhub.tv.data.repository.PreferencesManager
import com.iptvhub.tv.data.sync.QrCodeGenerator
import com.iptvhub.tv.data.sync.QrSyncServer
import com.iptvhub.tv.databinding.DialogQrSyncBinding

class QrSyncDialog(
    context: Context,
    private val onSyncFinished: (() -> Unit)? = null
) : Dialog(context), QrSyncServer.SyncServerListener {

    private lateinit var binding: DialogQrSyncBinding
    private var syncServer: QrSyncServer? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        binding = DialogQrSyncBinding.inflate(layoutInflater)
        setContentView(binding.root)

        window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        window?.setDimAmount(0.75f)

        setCancelable(true)
        setCanceledOnTouchOutside(true)

        binding.btnQrClose.setOnClickListener { dismiss() }
        binding.btnDone.setOnClickListener { dismiss() }

        startServerAndGenerateQr()
    }

    override fun onStart() {
        super.onStart()
        binding.btnDone.post { binding.btnDone.requestFocus() }
    }

    private fun startServerAndGenerateQr() {
        syncServer = QrSyncServer(context, this)
        val started = syncServer!!.start()

        if (!started) {
            binding.txtQrStatus.text = context.getString(R.string.qr_sync_error_network)
            binding.qrProgress.visibility = View.GONE
            return
        }

        val ips = syncServer!!.getLocalIpAddresses()
        val primaryIp = ips.firstOrNull() ?: "127.0.0.1"
        val port = syncServer!!.port
        val token = syncServer!!.authToken
        val lang = PreferencesManager.getAppLanguage()

        val url = "http://$primaryIp:$port/?token=$token&lang=$lang"
        binding.txtQrUrl.text = url

        // Génération asynchrone du QR Code
        Thread {
            val qrBitmap = QrCodeGenerator.generate(
                content = url,
                width = 512,
                height = 512,
                foregroundColor = Color.BLACK,
                backgroundColor = Color.WHITE
            )
            binding.root.post {
                binding.qrProgress.visibility = View.GONE
                if (qrBitmap != null) {
                    binding.imgQrCode.setImageBitmap(qrBitmap)
                } else {
                    binding.txtQrStatus.text = context.getString(R.string.qr_sync_error_qrcode)
                }
            }
        }.start()
    }

    override fun onClientConnected(clientIp: String) {
        binding.txtQrStatus.text = context.getString(R.string.qr_sync_connected, clientIp)
        binding.statusIndicatorDot.backgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#3B82F6"))
    }

    override fun onExportCompleted() {
        binding.txtQrStatus.text = context.getString(R.string.toast_export_success)
        binding.statusIndicatorDot.backgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#10B981"))
    }

    override fun onImportStarted() {
        binding.syncAnimSpinner.visibility = View.VISIBLE
        binding.txtQrStatus.text = context.getString(R.string.qr_sync_in_progress)
        binding.statusIndicatorDot.backgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#38BDF8"))
    }

    override fun onImportProgress(step: String) {
        binding.syncAnimSpinner.visibility = View.VISIBLE
        binding.txtQrStatus.text = step
    }

    override fun onImportCompleted(stats: Map<String, Int>) {
        binding.syncAnimSpinner.visibility = View.GONE
        val lists = stats["playlists_synced"] ?: 0
        val live = stats["live_channels_synced"] ?: 0
        val vod = stats["movies_synced"] ?: 0
        val series = stats["series_synced"] ?: 0
        val favs = stats["favorites_added"] ?: 0
        val filters = stats["disabled_groups_synced"] ?: 0

        val detailMsg = if (live > 0 || vod > 0 || series > 0) {
            "Synchronisation réussie : $live chaînes, $vod films, $series séries, $favs favoris"
        } else {
            context.getString(R.string.qr_sync_success_details, lists, favs, filters)
        }
        binding.txtQrStatus.text = detailMsg
        binding.statusIndicatorDot.backgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#10B981"))
        binding.btnDone.requestFocus()
        Toast.makeText(context, context.getString(R.string.qr_sync_success_toast), Toast.LENGTH_LONG).show()
        onSyncFinished?.invoke()
    }

    override fun onError(message: String) {
        binding.syncAnimSpinner.visibility = View.GONE
        binding.txtQrStatus.text = "❌ $message"
        binding.statusIndicatorDot.backgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#EF4444"))
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        syncServer?.stop()
    }
}
