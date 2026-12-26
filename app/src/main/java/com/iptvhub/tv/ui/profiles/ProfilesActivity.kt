package com.iptvhub.tv.ui.profiles

import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.iptvhub.tv.R
import com.iptvhub.tv.data.api.XtreamApiClient
import com.iptvhub.tv.data.model.CustomChannelList
import com.iptvhub.tv.data.model.PlaylistProfile
import com.iptvhub.tv.data.repository.IptvRepository
import com.iptvhub.tv.data.repository.PreferencesManager
import com.iptvhub.tv.databinding.ActivityProfilesBinding
import com.iptvhub.tv.databinding.DialogCustomListEditBinding
import com.iptvhub.tv.ui.adapter.CustomListCardAdapter
import com.iptvhub.tv.ui.adapter.PlaylistCardAdapter
import com.iptvhub.tv.ui.adapter.ProviderSelectionAdapter
import com.iptvhub.tv.ui.base.BaseActivity
import com.iptvhub.tv.ui.login.LoginActivity
import android.util.Log
import com.iptvhub.tv.ui.main.MainActivity
import com.iptvhub.tv.util.TvSearchHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ProfilesActivity : BaseActivity() {

    enum class Tab {
        PLAYLISTS,
        CUSTOM_LISTS
    }

    private lateinit var binding: ActivityProfilesBinding
    private var currentTab: Tab = Tab.PLAYLISTS

    private lateinit var playlistAdapter: PlaylistCardAdapter
    private lateinit var customListAdapter: CustomListCardAdapter
    private var refreshAccountJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityProfilesBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupUI()
        loadData()
    }

    override fun onResume() {
        super.onResume()
        loadData()
    }

    private fun setupUI() {
        // Gestion de la touche retour télécommande
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (currentTab == Tab.CUSTOM_LISTS) {
                    switchTab(Tab.PLAYLISTS)
                    binding.tabPlaylists.requestFocus()
                } else {
                    isEnabled = false
                    finish()
                }
            }
        })

        // Onglets
        binding.tabPlaylists.setOnClickListener {
            switchTab(Tab.PLAYLISTS)
        }
        binding.tabCustomLists.setOnClickListener {
            switchTab(Tab.CUSTOM_LISTS)
        }

        // Navigation D-Pad sur les onglets
        binding.tabPlaylists.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN) {
                when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        binding.tabCustomLists.requestFocus()
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        focusFirstCard()
                        true
                    }
                    else -> false
                }
            } else false
        }

        binding.tabCustomLists.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN) {
                when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        binding.btnAddProfile.requestFocus()
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                        binding.tabPlaylists.requestFocus()
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        focusFirstCard()
                        true
                    }
                    else -> false
                }
            } else false
        }

        binding.btnAddProfile.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN) {
                when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                        binding.tabCustomLists.requestFocus()
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        focusFirstCard()
                        true
                    }
                    else -> false
                }
            } else false
        }

        // Configuration RecyclerView vertical
        binding.recyclerProfiles.layoutManager = LinearLayoutManager(this)
        (binding.recyclerProfiles.itemAnimator as? androidx.recyclerview.widget.SimpleItemAnimator)?.supportsChangeAnimations = false

        playlistAdapter = PlaylistCardAdapter(
            profiles = emptyList(),
            activeProfileId = PreferencesManager.getActiveProfile()?.id,
            onProfileClick = { profile ->
                switchAndOpen(profile)
            },
            onProfileFilter = { profile ->
                openFilterCategories(profile)
            },
            onProfileSync = { profile ->
                syncPlaylist(profile)
            },
            onProfileEdit = { profile ->
                editPlaylist(profile)
            },
            onProfileDelete = { profile ->
                confirmDeleteProfile(profile)
            }
        )

        customListAdapter = CustomListCardAdapter(
            customLists = emptyList(),
            onManageChannels = { customList ->
                openManageChannels(customList)
            },
            onRenameList = { customList ->
                showRenameCustomListDialog(customList)
            },
            onDeleteList = { customList ->
                confirmDeleteCustomList(customList)
            }
        )

        switchTab(Tab.PLAYLISTS)
        binding.tabPlaylists.post { binding.tabPlaylists.requestFocus() }
    }

    private fun focusFirstCard() {
        val adapter = binding.recyclerProfiles.adapter
        if (adapter != null && adapter.itemCount > 0) {
            binding.recyclerProfiles.scrollToPosition(0)
            binding.recyclerProfiles.post {
                binding.recyclerProfiles.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus()
                    ?: binding.recyclerProfiles.getChildAt(0)?.requestFocus()
            }
        }
    }

    private fun openFilterCategories(profile: PlaylistProfile) {
        val intent = Intent(this, FilterCategoriesActivity::class.java).apply {
            putExtra(FilterCategoriesActivity.EXTRA_PROFILE_ID, profile.id)
        }
        startActivity(intent)
    }

    private fun switchTab(tab: Tab) {
        currentTab = tab
        if (tab == Tab.PLAYLISTS) {
            binding.tabPlaylists.isSelected = true
            binding.tabCustomLists.isSelected = false
            binding.btnAddProfile.text = getString(R.string.btn_add_playlist)
            binding.btnAddProfile.setOnClickListener {
                val intent = Intent(this, LoginActivity::class.java).apply {
                    putExtra("IS_ADDING_NEW", true)
                }
                startActivity(intent)
            }
            binding.recyclerProfiles.adapter = playlistAdapter
        } else {
            binding.tabPlaylists.isSelected = false
            binding.tabCustomLists.isSelected = true
            binding.btnAddProfile.text = getString(R.string.btn_new_custom_list)
            binding.btnAddProfile.setOnClickListener {
                showCreateCustomListDialog()
            }
            binding.recyclerProfiles.adapter = customListAdapter
        }
        loadData()
    }

    private fun loadData() {
        if (currentTab == Tab.PLAYLISTS) {
            val profiles = PreferencesManager.getAllProfiles()
            val activeId = PreferencesManager.getActiveProfile()?.id

            // Si le profil actif a ses compteurs à 0 mais qu'IptvRepository a déjà les flux en mémoire
            val active = profiles.find { it.id == activeId }
            if (active != null && active.liveCount == 0 && active.movieCount == 0 && active.seriesCount == 0) {
                if (IptvRepository.rawLiveStreams.isNotEmpty() || IptvRepository.rawVodStreams.isNotEmpty() || IptvRepository.rawSeriesList.isNotEmpty()) {
                    if (IptvRepository.rawLiveStreams.isNotEmpty()) active.liveCount = IptvRepository.rawLiveStreams.size
                    if (IptvRepository.rawVodStreams.isNotEmpty()) active.movieCount = IptvRepository.rawVodStreams.size
                    if (IptvRepository.rawSeriesList.isNotEmpty()) active.seriesCount = IptvRepository.rawSeriesList.size
                    PreferencesManager.saveOrUpdateProfile(active)
                }
            }

            playlistAdapter.updateData(profiles, activeId)
            if (profiles.isEmpty()) {
                binding.txtNoProfiles.text = getString(R.string.profiles_empty)
                binding.txtNoProfiles.visibility = View.VISIBLE
            } else {
                binding.txtNoProfiles.visibility = View.GONE
            }
            refreshXtreamAccountInfos(profiles)
        } else {
            val customLists = PreferencesManager.getAllCustomLists()
            customListAdapter.updateData(customLists)
            if (customLists.isEmpty()) {
                binding.txtNoProfiles.text = getString(R.string.no_custom_lists_yet)
                binding.txtNoProfiles.visibility = View.VISIBLE
            } else {
                binding.txtNoProfiles.visibility = View.GONE
            }
        }
    }

    private fun refreshXtreamAccountInfos(profiles: List<PlaylistProfile>) {
        refreshAccountJob?.cancel()
        refreshAccountJob = lifecycleScope.launch(Dispatchers.IO) {
            var anyChanged = false
            for (profile in profiles) {
                if (profile.serverUrl.isNotBlank() && profile.username.isNotBlank() && profile.password.isNotBlank()) {
                    try {
                        val client = XtreamApiClient(profile.serverUrl, profile.username, profile.password)
                        val auth = client.authenticate()
                        val uInfo = auth.userInfo
                        if (uInfo != null) {
                            val newStatus = uInfo.status ?: "Active"
                            val newExp = uInfo.expDate
                            val newMax = uInfo.maxConnections ?: "1"
                            val newActive = uInfo.activeCons ?: "0"

                            if (profile.accountStatus != newStatus ||
                                profile.expDate != newExp ||
                                profile.maxConnections != newMax ||
                                profile.activeCons != newActive
                            ) {
                                profile.accountStatus = newStatus
                                profile.expDate = newExp
                                profile.maxConnections = newMax
                                profile.activeCons = newActive
                                anyChanged = true
                            }
                        }

                        // Si les compteurs de chaînes, films et séries sont à 0, interroger l'API
                        if (profile.liveCount == 0 && profile.movieCount == 0 && profile.seriesCount == 0) {
                            try {
                                val liveStreams = client.getLiveStreams()
                                val vodStreams = client.getVodStreams()
                                val seriesList = client.getSeries()
                                profile.liveCount = liveStreams.size
                                profile.movieCount = vodStreams.size
                                profile.seriesCount = seriesList.size
                                anyChanged = true
                            } catch (e: Exception) {
                                Log.w("ProfilesActivity", "Échec récupération flux pour ${profile.name}: ${e.message}")
                            }
                        }

                        if (anyChanged) {
                            PreferencesManager.saveOrUpdateProfile(profile)
                        }
                    } catch (e: Exception) {
                        Log.w("ProfilesActivity", "Échec rafraîchissement compte pour ${profile.name}: ${e.message}")
                    }
                }
            }
            if (anyChanged) {
                withContext(Dispatchers.Main) {
                    if (currentTab == Tab.PLAYLISTS) {
                        val updatedProfiles = PreferencesManager.getAllProfiles()
                        val activeId = PreferencesManager.getActiveProfile()?.id
                        playlistAdapter.updateData(updatedProfiles, activeId)
                    }
                }
            }
        }
    }

    private fun switchAndOpen(profile: PlaylistProfile) {
        PreferencesManager.setActiveProfileId(profile.id)
        IptvRepository.switchProfile()

        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
        }
        startActivity(intent)
        finish()
    }

    private fun editPlaylist(profile: PlaylistProfile) {
        val intent = Intent(this, LoginActivity::class.java).apply {
            putExtra("EXISTING_ID", profile.id)
            putExtra("IS_ADDING_NEW", true)
        }
        startActivity(intent)
    }

    private fun syncPlaylist(profile: PlaylistProfile) {
        binding.progressLoading.visibility = View.VISIBLE
        Toast.makeText(this, getString(R.string.toast_syncing_playlist, profile.name), Toast.LENGTH_SHORT).show()

        lifecycleScope.launch {
            try {
                val client = XtreamApiClient(profile.serverUrl, profile.username, profile.password)
                val auth = withContext(Dispatchers.IO) { client.authenticate() }
                val uInfo = auth.userInfo
                if (uInfo != null) {
                    profile.accountStatus = uInfo.status ?: "Active"
                    profile.expDate = uInfo.expDate
                    profile.maxConnections = uInfo.maxConnections ?: "1"
                    profile.activeCons = uInfo.activeCons ?: "0"
                }

                // Récupération des compteurs
                val liveStreams = withContext(Dispatchers.IO) {
                    try { client.getLiveStreams() } catch (e: Exception) { emptyList() }
                }
                val vodStreams = withContext(Dispatchers.IO) {
                    try { client.getVodStreams() } catch (e: Exception) { emptyList() }
                }
                val seriesList = withContext(Dispatchers.IO) {
                    try { client.getSeries() } catch (e: Exception) { emptyList() }
                }

                profile.liveCount = liveStreams.size
                profile.movieCount = vodStreams.size
                profile.seriesCount = seriesList.size

                PreferencesManager.saveOrUpdateProfile(profile)
                loadData()
                Toast.makeText(this@ProfilesActivity, getString(R.string.toast_sync_success), Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this@ProfilesActivity, getString(R.string.toast_sync_error, e.localizedMessage ?: ""), Toast.LENGTH_LONG).show()
            } finally {
                binding.progressLoading.visibility = View.GONE
            }
        }
    }

    private fun confirmDeleteProfile(profile: PlaylistProfile) {
        val dialog = AlertDialog.Builder(this)
            .setTitle(getString(R.string.dialog_delete_playlist_title))
            .setMessage(getString(R.string.dialog_delete_playlist_message, profile.name))
            .setPositiveButton(getString(R.string.btn_delete)) { _, _ ->
                PreferencesManager.deleteProfile(profile.id)
                loadData()
                if (PreferencesManager.getAllProfiles().isEmpty()) {
                    val intent = Intent(this, LoginActivity::class.java)
                    startActivity(intent)
                    finish()
                }
            }
            .setNegativeButton(getString(R.string.btn_cancel), null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.requestFocus()
        }
        dialog.show()
    }

    // =========================================================================
    // GESTION DES LISTES PERSONNALISÉES
    // =========================================================================

    private fun showCreateCustomListDialog() {
        val profiles = PreferencesManager.getAllProfiles()
        if (profiles.isEmpty()) {
            Toast.makeText(this, "Veuillez d'abord ajouter une playlist", Toast.LENGTH_SHORT).show()
            return
        }

        val dialogBinding = DialogCustomListEditBinding.inflate(layoutInflater)
        val dialog = AlertDialog.Builder(this)
            .setView(dialogBinding.root)
            .create()

        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        dialogBinding.txtDialogTitle.text = getString(R.string.dialog_new_custom_list_title)
        dialogBinding.btnDialogConfirm.text = getString(R.string.btn_create_custom_list)

        var selectedProfile = PreferencesManager.getActiveProfile() ?: profiles.first()

        val adapter = ProviderSelectionAdapter(profiles, selectedProfile.id) { chosen ->
            selectedProfile = chosen
        }
        dialogBinding.recyclerDialogProviders.layoutManager =
            LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        (dialogBinding.recyclerDialogProviders.itemAnimator as? androidx.recyclerview.widget.SimpleItemAnimator)?.supportsChangeAnimations = false
        dialogBinding.recyclerDialogProviders.adapter = adapter

        // Configuration TV D-Pad pour l'EditText
        TvSearchHelper.setupTvInputField(dialogBinding.editCustomListName)

        dialogBinding.btnDialogCancel.setOnClickListener {
            dialog.dismiss()
        }

        dialogBinding.btnDialogConfirm.setOnClickListener {
            val listName = dialogBinding.editCustomListName.text.toString().trim()
            if (listName.isBlank()) {
                Toast.makeText(this, getString(R.string.dialog_custom_list_name_hint), Toast.LENGTH_SHORT).show()
                dialogBinding.editCustomListName.requestFocus()
                return@setOnClickListener
            }

            val chosenProfile = profiles.find { it.id == adapter.getSelectedProfileId() } ?: selectedProfile
            val newList = CustomChannelList(
                name = listName,
                playlistProfileId = chosenProfile.id,
                playlistName = chosenProfile.name,
                createdAt = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US).format(java.util.Date())
            )
            PreferencesManager.saveOrUpdateCustomList(newList)
            loadData()
            dialog.dismiss()
            openManageChannels(newList)
        }

        dialog.setOnShowListener {
            dialogBinding.editCustomListName.requestFocus()
        }
        dialog.show()
    }

    private fun showRenameCustomListDialog(customList: CustomChannelList) {
        val profiles = PreferencesManager.getAllProfiles()
        val dialogBinding = DialogCustomListEditBinding.inflate(layoutInflater)
        val dialog = AlertDialog.Builder(this)
            .setView(dialogBinding.root)
            .create()

        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        dialogBinding.txtDialogTitle.text = getString(R.string.dialog_edit_custom_list_title)
        dialogBinding.btnDialogConfirm.text = getString(R.string.btn_save_settings)
        dialogBinding.editCustomListName.setText(customList.name)

        var selectedProfileId = customList.playlistProfileId.ifBlank {
            PreferencesManager.getActiveProfile()?.id ?: profiles.firstOrNull()?.id.orEmpty()
        }

        val adapter = ProviderSelectionAdapter(profiles, selectedProfileId) { chosen ->
            selectedProfileId = chosen.id
        }
        dialogBinding.recyclerDialogProviders.layoutManager =
            LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        (dialogBinding.recyclerDialogProviders.itemAnimator as? androidx.recyclerview.widget.SimpleItemAnimator)?.supportsChangeAnimations = false
        dialogBinding.recyclerDialogProviders.adapter = adapter

        // Configuration TV D-Pad pour l'EditText
        TvSearchHelper.setupTvInputField(dialogBinding.editCustomListName)

        dialogBinding.btnDialogCancel.setOnClickListener {
            dialog.dismiss()
        }

        dialogBinding.btnDialogConfirm.setOnClickListener {
            val listName = dialogBinding.editCustomListName.text.toString().trim()
            if (listName.isBlank()) {
                Toast.makeText(this, getString(R.string.dialog_custom_list_name_hint), Toast.LENGTH_SHORT).show()
                dialogBinding.editCustomListName.requestFocus()
                return@setOnClickListener
            }

            val chosenProfile = profiles.find { it.id == adapter.getSelectedProfileId() }
            customList.name = listName
            if (chosenProfile != null) {
                customList.playlistProfileId = chosenProfile.id
                customList.playlistName = chosenProfile.name
            }
            PreferencesManager.saveOrUpdateCustomList(customList)
            loadData()
            dialog.dismiss()
        }

        dialog.setOnShowListener {
            dialogBinding.editCustomListName.requestFocus()
        }
        dialog.show()
    }

    private fun confirmDeleteCustomList(customList: CustomChannelList) {
        val dialog = AlertDialog.Builder(this)
            .setTitle(getString(R.string.dialog_delete_custom_list_title))
            .setMessage(getString(R.string.dialog_delete_custom_list_message, customList.name))
            .setPositiveButton(getString(R.string.btn_delete)) { _, _ ->
                PreferencesManager.deleteCustomList(customList.id)
                loadData()
            }
            .setNegativeButton(getString(R.string.btn_cancel), null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.requestFocus()
        }
        dialog.show()
    }

    private fun openManageChannels(customList: CustomChannelList) {
        val intent = Intent(this, ManageCustomListChannelsActivity::class.java).apply {
            putExtra(ManageCustomListChannelsActivity.EXTRA_LIST_ID, customList.id)
        }
        startActivity(intent)
    }
}
