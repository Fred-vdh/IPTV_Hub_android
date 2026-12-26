package com.iptvhub.tv.ui.login

import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.iptvhub.tv.data.api.XtreamApiClient
import com.iptvhub.tv.data.model.PlaylistProfile
import com.iptvhub.tv.data.repository.IptvRepository
import com.iptvhub.tv.data.repository.PreferencesManager
import com.iptvhub.tv.databinding.ActivityLoginBinding
import com.iptvhub.tv.ui.base.BaseActivity
import com.iptvhub.tv.ui.main.MainActivity
import com.iptvhub.tv.ui.profiles.ProfilesActivity
import kotlinx.coroutines.launch

class LoginActivity : BaseActivity() {

    private lateinit var binding: ActivityLoginBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val isAddingNew = intent.getBooleanExtra("IS_ADDING_NEW", false)
        val existingProfileId = intent.getStringExtra("EXISTING_ID")?.takeIf { it.isNotBlank() }
        val activeProfile = PreferencesManager.getActiveProfile()

        // Démarrage direct : Si un profil existe déjà et qu'on n'est pas en mode ajout/édition,
        // basculer IMMÉDIATEMENT sur MainActivity sans charger ni afficher l'interface de connexion.
        if (!isAddingNew && existingProfileId == null && activeProfile != null && activeProfile.serverUrl.isNotBlank()) {
            IptvRepository.initClient(activeProfile.serverUrl, activeProfile.username, activeProfile.password)
            val intent = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
            }
            startActivity(intent)
            finish()
            return
        }

        binding = ActivityLoginBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val allProfiles = PreferencesManager.getAllProfiles()
        val editingProfile = if (existingProfileId != null) allProfiles.find { it.id == existingProfileId } else null

        // Affichage du bouton "Mes Playlists" si des profils existent
        if (allProfiles.isNotEmpty()) {
            binding.btnViewProfiles.visibility = View.VISIBLE
            binding.btnLogin.nextFocusDownId = binding.btnViewProfiles.id
            binding.btnViewProfiles.nextFocusUpId = binding.btnLogin.id
            binding.btnViewProfiles.nextFocusDownId = binding.btnLoginQrSync.id
            binding.btnLoginQrSync.nextFocusUpId = binding.btnViewProfiles.id
            binding.btnViewProfiles.setOnClickListener {
                startActivity(Intent(this, ProfilesActivity::class.java))
                if (!isAddingNew) finish()
            }
        } else {
            binding.btnViewProfiles.visibility = View.GONE
            binding.btnLogin.nextFocusDownId = binding.btnLoginQrSync.id
            binding.btnLoginQrSync.nextFocusUpId = binding.btnLogin.id
        }

        // Passerelle de synchronisation QR Code depuis l'écran de connexion
        binding.btnLoginQrSync.setOnClickListener {
            val dialog = com.iptvhub.tv.ui.sync.QrSyncDialog(this) {
                val updatedProfile = PreferencesManager.getActiveProfile()
                if (updatedProfile != null && updatedProfile.serverUrl.isNotBlank()) {
                    IptvRepository.initClient(updatedProfile.serverUrl, updatedProfile.username, updatedProfile.password)
                    val intent = Intent(this, MainActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
                    }
                    startActivity(intent)
                    finish()
                }
            }
            dialog.show()
        }

        // Pré-remplissage en mode édition/reconnexion
        val profileToPrefill = editingProfile ?: if (!isAddingNew) activeProfile else null
        if (profileToPrefill != null) {
            binding.editPlaylistName.setText(profileToPrefill.name)
            binding.editServer.setText(profileToPrefill.serverUrl)
            binding.editUsername.setText(profileToPrefill.username)
            binding.editPassword.setText(profileToPrefill.password)
        } else if (isAddingNew) {
            binding.editPlaylistName.setText("Playlist ${allProfiles.size + 1}")
            binding.editServer.setText("")
            binding.editUsername.setText("")
            binding.editPassword.setText("")
        }

        // Configuration TV des zones de texte (Navigation D-Pad, focus en 2 temps)
        com.iptvhub.tv.util.TvSearchHelper.setupTvInputField(binding.editPlaylistName)
        com.iptvhub.tv.util.TvSearchHelper.setupTvInputField(binding.editServer)
        com.iptvhub.tv.util.TvSearchHelper.setupTvInputField(binding.editUsername)
        com.iptvhub.tv.util.TvSearchHelper.setupTvInputField(binding.editPassword)

        binding.btnLogin.setOnClickListener {
            val playlistName = binding.editPlaylistName.text.toString().trim().ifBlank { "Ma Playlist" }
            val server = binding.editServer.text.toString().trim()
            val user = binding.editUsername.text.toString().trim()
            val pass = binding.editPassword.text.toString().trim()

            if (server.isBlank() || user.isBlank() || pass.isBlank()) {
                showError("Veuillez renseigner le Serveur, Utilisateur et Mot de passe.")
                return@setOnClickListener
            }

            performLogin(playlistName, server, user, pass, existingId = editingProfile?.id)
        }

        if (binding.editServer.text.isNullOrBlank()) {
            binding.editServer.requestFocus()
        } else {
            binding.btnLogin.requestFocus()
        }
    }

    private fun performLogin(name: String, server: String, user: String, pass: String, existingId: String? = null) {
        setLoading(true)
        binding.txtStatus.visibility = View.GONE

        lifecycleScope.launch {
            try {
                val client = XtreamApiClient(server, user, pass)
                val auth = client.authenticate()
                val uInfo = auth.userInfo
                val expDate = uInfo?.expDate

                val existingProfile = if (existingId != null) PreferencesManager.getAllProfiles().find { it.id == existingId } else null

                // Sauvegarde du profil dans la liste des playlists (mise à jour en place si existingId est fourni)
                val profile = PlaylistProfile(
                    id = existingId ?: java.util.UUID.randomUUID().toString(),
                    name = name,
                    serverUrl = server,
                    username = user,
                    password = pass,
                    expDate = expDate,
                    isDefault = true,
                    playlistType = existingProfile?.playlistType ?: "xtream",
                    accountStatus = uInfo?.status ?: "Active",
                    maxConnections = uInfo?.maxConnections ?: "1",
                    activeCons = uInfo?.activeCons ?: "0",
                    liveCount = existingProfile?.liveCount ?: 0,
                    movieCount = existingProfile?.movieCount ?: 0,
                    seriesCount = existingProfile?.seriesCount ?: 0
                )
                PreferencesManager.saveOrUpdateProfile(profile)
                PreferencesManager.setActiveProfileId(profile.id)
                IptvRepository.switchProfile()

                // Navigation vers le Dashboard TV
                val intent = Intent(this@LoginActivity, MainActivity::class.java)
                startActivity(intent)
                finish()
            } catch (e: Exception) {
                setLoading(false)
                showError("Erreur : ${e.localizedMessage ?: "Connexion échouée"}")
                binding.btnLogin.requestFocus()
            }
        }
    }

    private fun setLoading(isLoading: Boolean) {
        binding.progressBar.visibility = if (isLoading) View.VISIBLE else View.GONE
        binding.btnLogin.isEnabled = !isLoading
        binding.btnLogin.alpha = if (isLoading) 0.5f else 1.0f
    }

    private fun showError(msg: String) {
        binding.txtStatus.text = msg
        binding.txtStatus.visibility = View.VISIBLE
    }
}
