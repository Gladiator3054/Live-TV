package com.livetv.app.ui

import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.livetv.app.R
import com.livetv.app.data.Categories
import com.livetv.app.data.Channel
import com.livetv.app.data.ChannelRepository
import com.livetv.app.data.ChannelSession
import com.livetv.app.databinding.ActivityMainBinding
import com.livetv.app.util.AppUpdater
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var repository: ChannelRepository
    private lateinit var categoryAdapter: CategoryAdapter
    private lateinit var channelAdapter: ChannelAdapter

    private var allChannels: List<Channel> = emptyList()
    private var filteredChannels: List<Channel> = emptyList()
    private var currentCategory: String = Categories.ALL
    private var searchQuery: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        repository = ChannelRepository(this)

        setupCategories()
        setupChannelGrid()
        setupControls()
        loadAllChannels()

        // Silently check for app updates in the background (once every 6 hours)
        AppUpdater.checkForUpdates(this, repository.prefs, silent = true)
    }

    override fun onResume() {
        super.onResume()
        if (allChannels.isNotEmpty()) {
            updateHeroCard()
            if (currentCategory == Categories.FAVORITES) {
                applyFilter()
            } else {
                channelAdapter.notifyDataSetChanged()
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        (binding.rvChannels.layoutManager as? GridLayoutManager)?.spanCount = calculateSpanCount()
    }

    private fun calculateSpanCount(): Int {
        val dpWidth = resources.configuration.screenWidthDp
        return when {
            dpWidth >= 900 -> 5
            dpWidth >= 700 -> 4
            dpWidth >= 520 -> 3
            else -> 2
        }
    }

    private fun setupCategories() {
        categoryAdapter = CategoryAdapter(Categories.defaultList) { category ->
            currentCategory = category
            applyFilter()
        }
        binding.rvCategories.layoutManager =
            LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        binding.rvCategories.adapter = categoryAdapter
    }

    private fun setupChannelGrid() {
        channelAdapter = ChannelAdapter(
            isFavorite = { id -> repository.prefs.isFavorite(id) },
            onChannelClick = { _, index -> openPlayer(index) },
            onFavoriteToggle = { ch ->
                val added = repository.prefs.toggleFavorite(ch.id)
                Toast.makeText(
                    this,
                    if (added) "Added ${ch.name} to Favorites" else "Removed from Favorites",
                    Toast.LENGTH_SHORT
                ).show()
                if (currentCategory == Categories.FAVORITES) applyFilter()
            }
        )
        binding.rvChannels.layoutManager = GridLayoutManager(this, calculateSpanCount())
        binding.rvChannels.adapter = channelAdapter
        binding.rvChannels.setHasFixedSize(true)
        binding.rvChannels.itemAnimator = null
    }

    private fun setupControls() {
        binding.btnSearchToggle.setOnClickListener {
            val showing = binding.searchContainer.visibility == View.VISIBLE
            if (showing) {
                binding.searchContainer.visibility = View.GONE
                binding.etSearch.setText("")
                hideKeyboard()
            } else {
                binding.searchContainer.visibility = View.VISIBLE
                binding.etSearch.requestFocus()
                showKeyboard()
            }
        }

        binding.btnClearSearch.setOnClickListener {
            binding.etSearch.setText("")
        }

        binding.etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                searchQuery = s?.toString()?.trim().orEmpty()
                applyFilter()
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        binding.btnManage.setOnClickListener { showPlaylistManager() }

        binding.swipeRefresh.setColorSchemeResources(R.color.accent_cyan, R.color.accent_violet)
        binding.swipeRefresh.setProgressBackgroundColorSchemeResource(R.color.bg_surface_elevated)
        binding.swipeRefresh.setOnRefreshListener { refreshOnlinePlaylists() }

        binding.heroCard.setOnClickListener {
            val target = findHeroChannel() ?: return@setOnClickListener
            val idxInFiltered = filteredChannels.indexOfFirst { it.id == target.id }
            if (idxInFiltered >= 0) {
                openPlayer(idxInFiltered)
            } else {
                ChannelSession.playlist = allChannels
                val allIdx = allChannels.indexOfFirst { it.id == target.id }.coerceAtLeast(0)
                ChannelSession.currentIndex = allIdx
                startActivity(Intent(this, PlayerActivity::class.java))
            }
        }
    }

    private fun loadAllChannels() {
        lifecycleScope.launch {
            allChannels = repository.loadChannels()
            updateHeroCard()
            applyFilter()
        }
    }

    private fun findHeroChannel(): Channel? {
        val lastId = repository.prefs.getLastChannelId()
        return if (lastId != null) {
            allChannels.firstOrNull { it.id == lastId }
                ?: allChannels.firstOrNull()
        } else {
            allChannels.firstOrNull { it.name.contains("PTV Sports", ignoreCase = true) }
                ?: allChannels.firstOrNull()
        }
    }

    private fun updateHeroCard() {
        val ch = findHeroChannel()
        if (ch == null) {
            binding.heroCard.visibility = View.GONE
            return
        }
        binding.heroCard.visibility = View.VISIBLE
        val isResume = repository.prefs.getLastChannelId() == ch.id
        binding.tvHeroLabel.text = if (isResume) "CONTINUE WATCHING" else "FEATURED LIVE CHANNEL"
        binding.tvHeroTitle.text = ch.name
        val q = if (ch.quality.isNotBlank()) " • ${ch.quality}" else ""
        binding.tvHeroMeta.text = "${ch.category}$q • Tap to play smoothly"
    }

    private fun applyFilter() {
        val favs = repository.prefs.getFavorites()
        val byCat = when (currentCategory) {
            Categories.ALL -> allChannels
            Categories.FAVORITES -> allChannels.filter { favs.contains(it.id) }
            Categories.CUSTOM -> allChannels.filter { it.isCustom || it.category == Categories.CUSTOM }
            else -> allChannels.filter { it.category.equals(currentCategory, ignoreCase = true) }
        }

        filteredChannels = if (searchQuery.isBlank()) {
            byCat
        } else {
            val q = searchQuery.lowercase()
            byCat.filter {
                it.name.lowercase().contains(q) || it.category.lowercase().contains(q)
            }
        }

        channelAdapter.submitList(filteredChannels)
        binding.tvSectionTitle.text = when {
            searchQuery.isNotBlank() -> "Search Results"
            currentCategory == Categories.ALL -> "All Live Channels"
            currentCategory == Categories.FAVORITES -> "Favorite Channels"
            else -> "$currentCategory Channels"
        }
        binding.tvChannelCount.text = "${filteredChannels.size} channels"
        binding.emptyView.visibility = if (filteredChannels.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun openPlayer(index: Int) {
        if (filteredChannels.isEmpty()) return
        val safeIdx = index.coerceIn(0, filteredChannels.lastIndex)
        ChannelSession.playlist = filteredChannels
        ChannelSession.currentIndex = safeIdx
        repository.prefs.setLastChannelId(filteredChannels[safeIdx].id)
        startActivity(Intent(this, PlayerActivity::class.java))
    }

    private fun refreshOnlinePlaylists() {
        lifecycleScope.launch {
            binding.swipeRefresh.isRefreshing = true
            val count = repository.refreshFromPublicPlaylists()
            allChannels = repository.loadChannels()
            applyFilter()
            updateHeroCard()
            binding.swipeRefresh.isRefreshing = false
            Toast.makeText(
                this@MainActivity,
                if (count > 0) "Updated $count free-to-air channels!" else "Couldn't refresh online. Using saved channels.",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun showPlaylistManager() {
        val dialog = BottomSheetDialog(this)
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_playlist_manager, null)
        dialog.setContentView(view)

        val ver = AppUpdater.getCurrentVersionName(this)
        val src = AppUpdater.getActiveUpdateSource(repository.prefs)
        view.findViewById<TextView>(R.id.tvManagerVersion).text =
            if (src.isNotBlank()) "Version $ver • Auto-update active" else "Version $ver • Set update source below"

        view.findViewById<View>(R.id.optCheckUpdate).setOnClickListener {
            dialog.dismiss()
            if (AppUpdater.getActiveUpdateSource(repository.prefs).isBlank()) {
                showUpdateSourceDialog(checkAfterSave = true)
            } else {
                AppUpdater.checkForUpdates(this, repository.prefs, silent = false)
            }
        }
        view.findViewById<View>(R.id.optSetUpdateSource).setOnClickListener {
            dialog.dismiss()
            showUpdateSourceDialog(checkAfterSave = false)
        }
        view.findViewById<View>(R.id.optRefreshOnline).setOnClickListener {
            dialog.dismiss()
            refreshOnlinePlaylists()
        }
        view.findViewById<View>(R.id.optAddChannel).setOnClickListener {
            dialog.dismiss()
            showAddChannelDialog()
        }
        view.findViewById<View>(R.id.optImportM3u).setOnClickListener {
            dialog.dismiss()
            showImportM3uDialog()
        }
        view.findViewById<View>(R.id.optResetDefaults).setOnClickListener {
            dialog.dismiss()
            repository.prefs.clearCustomAndSynced()
            loadAllChannels()
            Toast.makeText(this, "Reset to default curated channels", Toast.LENGTH_SHORT).show()
        }
        dialog.show()
    }

    private fun showUpdateSourceDialog(checkAfterSave: Boolean) {
        val input = EditText(this).apply {
            hint = "username/Live-TV  ya  https://.../version.json"
            setText(repository.prefs.getUpdateSource())
            setSingleLine(true)
            setPadding(48, 36, 48, 36)
        }
        AlertDialog.Builder(this)
            .setTitle("Auto-Update Source")
            .setMessage(
                "Apna GitHub repo (jaise: username/Live-TV) ya version.json link paste karein. " +
                    "Iske baad naya version aane par app khud notify, download aur update karegi!"
            )
            .setView(input)
            .setPositiveButton("Save & Check") { _, _ ->
                val value = input.text.toString().trim()
                repository.prefs.setUpdateSource(value)
                if (value.isNotEmpty() || checkAfterSave) {
                    AppUpdater.checkForUpdates(this, repository.prefs, silent = false)
                } else {
                    Toast.makeText(this, "Update source cleared", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showAddChannelDialog() {
        val v = LayoutInflater.from(this).inflate(R.layout.dialog_add_channel, null)
        val etName = v.findViewById<EditText>(R.id.etChName)
        val etUrl = v.findViewById<EditText>(R.id.etChUrl)
        val spCat = v.findViewById<Spinner>(R.id.spChCategory)

        val cats = listOf(
            Categories.PAK,
            Categories.IND,
            Categories.SPORTS,
            Categories.KIDS,
            Categories.DOCUMENTARY,
            Categories.CUSTOM
        )
        spCat.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, cats)

        AlertDialog.Builder(this)
            .setTitle("Add Live Channel")
            .setView(v)
            .setPositiveButton("Add") { _, _ ->
                val name = etName.text.toString().trim()
                val url = etUrl.text.toString().trim()
                val cat = cats[spCat.selectedItemPosition]
                if (name.isEmpty() || !url.startsWith("http")) {
                    Toast.makeText(this, "Enter a valid name and http/https stream URL", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val ch = Channel(
                    id = "custom_${System.currentTimeMillis()}",
                    name = name,
                    url = url,
                    category = cat,
                    quality = "LIVE",
                    isCustom = true
                )
                repository.prefs.addCustomChannel(ch)
                loadAllChannels()
                Toast.makeText(this, "Added $name", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showImportM3uDialog() {
        val input = EditText(this).apply {
            hint = "https://example.com/playlist.m3u"
            setSingleLine(true)
            setPadding(48, 36, 48, 36)
        }
        AlertDialog.Builder(this)
            .setTitle("Import M3U Playlist URL")
            .setMessage("Paste a public .m3u or .m3u8 playlist URL to add its channels.")
            .setView(input)
            .setPositiveButton("Import") { _, _ ->
                val url = input.text.toString().trim()
                if (!url.startsWith("http")) {
                    Toast.makeText(this, "Please enter a valid http/https URL", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                lifecycleScope.launch {
                    try {
                        val added = repository.importM3uUrl(url)
                        loadAllChannels()
                        Toast.makeText(
                            this@MainActivity,
                            if (added > 0) "Imported $added channels!" else "No valid channels found in URL",
                            Toast.LENGTH_SHORT
                        ).show()
                    } catch (e: Exception) {
                        Toast.makeText(
                            this@MainActivity,
                            "Import failed: ${e.message}",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun hideKeyboard() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(binding.etSearch.windowToken, 0)
    }

    private fun showKeyboard() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        imm.showSoftInput(binding.etSearch, InputMethodManager.SHOW_IMPLICIT)
    }
}
