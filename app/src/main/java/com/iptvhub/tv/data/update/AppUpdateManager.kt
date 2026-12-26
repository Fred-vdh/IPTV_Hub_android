package com.iptvhub.tv.data.update

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.FileProvider
import com.google.gson.Gson
import com.iptvhub.tv.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

data class UpdateInfo(
    val versionCode: Int = 0,
    val versionName: String = "",
    val apkUrl: String = "",
    val changelog: String = "",
    val minSdk: Int = 21
)

object AppUpdateManager {

    private const val TAG = "AppUpdateManager"

    @Volatile
    private var pendingInstallApk: File? = null

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    /**
     * Si l'utilisateur revient de l'écran système d'autorisation "Sources inconnues",
     * relance automatiquement l'installation de l'APK déjà téléchargé.
     */
    fun resumePendingInstallIfPermitted(activity: Activity) {
        val apkFile = pendingInstallApk ?: return
        if (!apkFile.exists()) {
            pendingInstallApk = null
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            activity.packageManager.canRequestPackageInstalls()
        ) {
            pendingInstallApk = null
            installApk(activity, apkFile)
        }
    }

    fun isUpdateUrlConfigured(): Boolean {
        val url = BuildConfig.UPDATE_URL.trim()
        return url.isNotBlank() &&
            !url.contains("VOTRE_COMPTE", ignoreCase = true) &&
            (url.startsWith("http://") || url.startsWith("https://"))
    }

    /**
     * Vérifie si une nouvelle version est disponible sur GitHub Releases (version.json).
     * @param silent true au démarrage (aucun toast en cas d'erreur / à jour), false depuis les Paramètres.
     */
    fun checkForUpdates(
        activity: Activity,
        scope: CoroutineScope,
        silent: Boolean = true
    ) {
        if (!isUpdateUrlConfigured()) {
            if (!silent) {
                Toast.makeText(
                    activity,
                    "URL de mise à jour non configurée dans version.properties",
                    Toast.LENGTH_LONG
                ).show()
            }
            return
        }

        if (!silent) {
            Toast.makeText(activity, "Vérification des mises à jour...", Toast.LENGTH_SHORT).show()
        }

        scope.launch {
            val info = fetchUpdateInfo()
            if (activity.isFinishing || activity.isDestroyed) return@launch

            if (info == null) {
                if (!silent) {
                    Toast.makeText(
                        activity,
                        "Impossible de vérifier les mises à jour (réseau ou URL)",
                        Toast.LENGTH_LONG
                    ).show()
                }
                return@launch
            }

            if (info.versionCode > BuildConfig.VERSION_CODE && info.apkUrl.isNotBlank()) {
                showUpdateAvailableDialog(activity, scope, info)
            } else if (!silent) {
                Toast.makeText(
                    activity,
                    "Vous utilisez déjà la dernière version (v${BuildConfig.VERSION_NAME})",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private suspend fun fetchUpdateInfo(): UpdateInfo? = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder()
                .url(BuildConfig.UPDATE_URL.trim())
                .header("Cache-Control", "no-cache")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    Log.w(TAG, "Échec version.json : HTTP ${resp.code}")
                    return@withContext null
                }
                val body = resp.body?.string() ?: return@withContext null
                Gson().fromJson(body, UpdateInfo::class.java)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Erreur vérification mise à jour : ${e.message}")
            null
        }
    }

    private fun showUpdateAvailableDialog(
        activity: Activity,
        scope: CoroutineScope,
        info: UpdateInfo
    ) {
        val message = buildString {
            append("Nouvelle version disponible : v${info.versionName} (build ${info.versionCode})\n")
            append("Version actuelle : v${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})")
            if (info.changelog.isNotBlank()) {
                append("\n\nNouveautés :\n")
                append(info.changelog)
            }
        }

        val dialog = AlertDialog.Builder(activity)
            .setTitle("Mise à jour disponible")
            .setMessage(message)
            .setPositiveButton("Mettre à jour") { _, _ ->
                downloadAndInstall(activity, scope, info)
            }
            .setNegativeButton("Plus tard", null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.requestFocus()
        }
        dialog.show()
    }

    private fun downloadAndInstall(
        activity: Activity,
        scope: CoroutineScope,
        info: UpdateInfo
    ) {
        val density = activity.resources.displayMetrics.density
        val pad = (24 * density).toInt()
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, pad / 2)
            gravity = Gravity.CENTER_HORIZONTAL
        }
        val statusText = TextView(activity).apply {
            text = "Téléchargement de v${info.versionName}..."
            textSize = 14f
        }
        val progressBar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = false
            max = 100
            progress = 0
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (12 * density).toInt()
            }
        }
        container.addView(statusText)
        container.addView(progressBar)

        val progressDialog = AlertDialog.Builder(activity)
            .setTitle("Téléchargement en cours")
            .setView(container)
            .setCancelable(false)
            .create()
        progressDialog.show()

        scope.launch {
            val apkFile = withContext(Dispatchers.IO) {
                downloadApk(activity, info.apkUrl) { pct ->
                    activity.runOnUiThread {
                        if (!activity.isFinishing && !activity.isDestroyed) {
                            progressBar.progress = pct
                            statusText.text = "Téléchargement de v${info.versionName}... $pct%"
                        }
                    }
                }
            }

            if (progressDialog.isShowing) {
                progressDialog.dismiss()
            }

            if (activity.isFinishing || activity.isDestroyed) return@launch

            if (apkFile == null || !apkFile.exists()) {
                Toast.makeText(
                    activity,
                    "Échec du téléchargement de la mise à jour",
                    Toast.LENGTH_LONG
                ).show()
                return@launch
            }

            installApk(activity, apkFile)
        }
    }

    private fun downloadApk(
        activity: Activity,
        url: String,
        onProgress: (Int) -> Unit
    ): File? {
        return try {
            val dir = File(activity.cacheDir, "updates").apply { mkdirs() }
            val target = File(dir, "update.apk")
            if (target.exists()) target.delete()

            val req = Request.Builder().url(url).build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    Log.e(TAG, "Échec téléchargement APK : HTTP ${resp.code}")
                    return null
                }
                val body = resp.body ?: return null
                val total = body.contentLength()
                var downloaded = 0L
                var lastPct = -1

                body.byteStream().use { input ->
                    FileOutputStream(target).use { output ->
                        val buffer = ByteArray(8192)
                        while (true) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            if (total > 0) {
                                val pct = ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
                                if (pct != lastPct) {
                                    lastPct = pct
                                    onProgress(pct)
                                }
                            }
                        }
                        output.flush()
                    }
                }
            }
            target
        } catch (e: Exception) {
            Log.e(TAG, "Erreur téléchargement APK", e)
            null
        }
    }

    private fun installApk(activity: Activity, apkFile: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !activity.packageManager.canRequestPackageInstalls()
        ) {
            pendingInstallApk = apkFile
            Toast.makeText(
                activity,
                "Autorisez l'installation puis revenez : l'installation reprendra automatiquement",
                Toast.LENGTH_LONG
            ).show()
            val settingsIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${activity.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            activity.startActivity(settingsIntent)
            return
        }
        pendingInstallApk = null

        val uri = FileProvider.getUriForFile(
            activity,
            "${activity.packageName}.fileprovider",
            apkFile
        )
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        activity.startActivity(installIntent)
    }
}
