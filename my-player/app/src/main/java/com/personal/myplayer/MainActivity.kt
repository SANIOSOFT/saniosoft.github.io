package com.personal.myplayer

import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.dispose
import coil.load
import com.personal.myplayer.databinding.ActivityMainBinding
import com.personal.myplayer.databinding.ItemChannelBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val ALL = "All"
private const val FAVORITES = "★ Favorites"
private const val YOUTUBE = "Pakistan on YouTube"

class MainActivity : AppCompatActivity() {
    private lateinit var ui: ActivityMainBinding
    private lateinit var store: Store
    private val channelAdapter = ChannelAdapter()
    private val groupAdapter = GroupAdapter()
    private var loaded: List<Channel> = emptyList()
    private var group = ALL

    private val pickFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) work("Playlist added") { store.addFile(uri) }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        ui = ActivityMainBinding.inflate(layoutInflater)
        setContentView(ui.root)
        store = Store(this)
        ui.groups.layoutManager = LinearLayoutManager(this, RecyclerView.HORIZONTAL, false)
        ui.groups.adapter = groupAdapter
        ui.groups.itemAnimator = null
        ui.channels.layoutManager = GridLayoutManager(this, columns())
        ui.channels.adapter = channelAdapter
        ui.search.doAfterTextChanged { showChannels() }
        ui.add.setOnClickListener { addDialog() }
        ui.settings.setOnClickListener { settingsDialog() }
        ui.add.requestFocus()
        reload()
    }

    override fun onResume() {
        super.onResume()
        showAll() // favorites and last channel may have changed in the player
    }

    override fun onConfigurationChanged(c: Configuration) {
        super.onConfigurationChanged(c)
        (ui.channels.layoutManager as GridLayoutManager).spanCount = columns()
    }

    private fun columns() = (resources.configuration.screenWidthDp / 300).coerceIn(1, 5)

    private fun reload() {
        lifecycleScope.launch {
            loaded = withContext(Dispatchers.IO) { store.loadAll() }
            showAll()
        }
    }

    private fun visible(): List<Channel> {
        val all = loaded + YOUTUBE_CHANNELS
        return if (store.adultFilter) all.filterNot(AdultFilter::matches) else all
    }

    private fun showAll() {
        val channels = visible()
        val groups = listOf(ALL, FAVORITES, YOUTUBE) + channels.map { it.group }.distinct().filter { it != YOUTUBE }
        if (group !in groups) group = ALL
        groupAdapter.submit(groups)
        val last = channels.firstOrNull(store::isLast)
        ui.last.visibility = if (last == null) View.GONE else View.VISIBLE
        ui.last.text = "▶  Continue: ${last?.name}"
        ui.last.setOnClickListener { if (last != null) open(last, channels) }
        showChannels()
    }

    private fun showChannels() {
        val q = ui.search.text.toString().trim()
        val list = visible().filter {
            (group == ALL || it.group == group || group == FAVORITES && store.isFavorite(it)) &&
                    (q.isEmpty() || it.name.contains(q, true))
        }
        channelAdapter.submit(list)
        ui.empty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
        ui.empty.text = when {
            q.isNotEmpty() -> "No channel matches \"$q\"."
            group == FAVORITES -> "No favorites yet.\nHold a channel to add it here."
            else -> "No channels here."
        }
    }

    private fun open(c: Channel, list: List<Channel>) {
        if (c.isYouTube) {
            try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(c.url))) }
            catch (e: ActivityNotFoundException) { toast("Install the YouTube app to watch this channel.") }
            return
        }
        val playable = list.filterNot { it.isYouTube }
        PlayerActivity.queue = playable
        PlayerActivity.index = playable.indexOf(c)
        startActivity(Intent(this, PlayerActivity::class.java))
    }

    // ---- dialogs ----

    private fun addDialog() {
        AlertDialog.Builder(this).setTitle("Add")
            .setItems(arrayOf("Playlist or stream link", "Playlist file from this device")) { _, i ->
                if (i == 0) linkDialog() else try { pickFile.launch(arrayOf("*/*")) }
                catch (e: ActivityNotFoundException) { toast("This device has no file picker. Add a link instead.") }
            }.show()
    }

    private fun linkDialog() {
        val url = field("Link (https://…)", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        val name = field("Name (optional)", InputType.TYPE_CLASS_TEXT)
        AlertDialog.Builder(this).setTitle("Add a link")
            .setMessage("Add only playlists and streams you have the right to watch.")
            .setView(column(url, name))
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Add") { _, _ ->
                val link = url.text.toString().trim()
                if (!link.startsWith("http://", true) && !link.startsWith("https://", true))
                    toast("The link must start with http:// or https://")
                else work("Added") { store.addLink(name.text.toString().trim(), link) }
            }.show()
    }

    private fun settingsDialog() {
        val filter = if (store.adultFilter) "On" else "Off"
        AlertDialog.Builder(this).setTitle("Settings")
            .setItems(arrayOf("Refresh playlists", "Remove a playlist or stream", "18+ filter: $filter",
                if (store.hasPin) "Change PIN" else "Set PIN")) { _, i ->
                when (i) {
                    0 -> refresh()
                    1 -> removeDialog()
                    2 -> if (store.adultFilter) withPin { setFilter(false) } else setFilter(true)
                    3 -> if (store.hasPin) withPin { newPin {} } else newPin {}
                }
            }.show()
    }

    private fun setFilter(on: Boolean) {
        store.adultFilter = on
        toast(if (on) "18+ filter is on" else "18+ filter is off")
        showAll()
    }

    private fun refresh() {
        busy(true)
        lifecycleScope.launch {
            val failed = withContext(Dispatchers.IO) { store.refresh() }
            busy(false)
            toast(if (failed.isEmpty()) "Playlists refreshed" else "Could not refresh: ${failed.joinToString()}")
            reload()
        }
    }

    private fun removeDialog() {
        val items = store.sources
        if (items.isEmpty()) return toast("Nothing has been added yet.")
        AlertDialog.Builder(this).setTitle("Remove")
            .setItems(items.map { it.name }.toTypedArray()) { _, i ->
                AlertDialog.Builder(this).setMessage("Remove \"${items[i].name}\"?")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Remove") { _, _ -> store.remove(items[i]); reload() }.show()
            }.show()
    }

    private fun withPin(then: () -> Unit) {
        if (!store.hasPin) return newPin(then)
        val pin = pinField("PIN")
        AlertDialog.Builder(this).setTitle("Enter PIN").setView(column(pin))
            .setNegativeButton("Cancel", null)
            .setPositiveButton("OK") { _, _ ->
                if (store.checkPin(pin.text.toString())) then() else toast("Wrong PIN")
            }.show()
    }

    private fun newPin(then: () -> Unit) {
        val pin = pinField("4 to 8 digits")
        AlertDialog.Builder(this).setTitle("Create a PIN").setView(column(pin))
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                if (pin.text.length in 4..8) { store.setPin(pin.text.toString()); toast("PIN saved"); then() }
                else toast("The PIN must have 4 to 8 digits")
            }.show()
    }

    private fun pinField(hint: String) =
        field(hint, InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD)

    private fun field(hint: String, type: Int) = EditText(this).apply {
        this.hint = hint; inputType = type; isSingleLine = true
        if (type and InputType.TYPE_NUMBER_VARIATION_PASSWORD != 0 && type and InputType.TYPE_CLASS_NUMBER != 0)
            transformationMethod = android.text.method.PasswordTransformationMethod.getInstance()
    }

    private fun column(vararg v: View) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val p = (20 * resources.displayMetrics.density).toInt()
        setPadding(p, p / 2, p, 0)
        v.forEach { addView(it, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT) }
    }

    private fun work(done: String, job: () -> Unit) {
        busy(true)
        lifecycleScope.launch {
            val error = withContext(Dispatchers.IO) {
                try { job(); null } catch (e: Exception) { e.message ?: "Something went wrong." }
            }
            busy(false)
            if (error == null) { toast(done); reload() }
            else AlertDialog.Builder(this@MainActivity).setTitle("Could not add it").setMessage(error)
                .setPositiveButton("OK", null).show()
        }
    }

    private fun busy(on: Boolean) { ui.progress.visibility = if (on) View.VISIBLE else View.GONE }
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    // ---- lists ----

    inner class GroupAdapter : RecyclerView.Adapter<GroupAdapter.VH>() {
        inner class VH(val t: TextView) : RecyclerView.ViewHolder(t)
        private var items: List<String> = emptyList()
        fun submit(l: List<String>) { if (l != items) { items = l; notifyDataSetChanged() } }
        override fun getItemCount() = items.size
        override fun onCreateViewHolder(p: ViewGroup, type: Int) =
            VH(TextView(androidx.appcompat.view.ContextThemeWrapper(p.context, R.style.AppTheme), null, 0, R.style.Btn).apply {
                val d = resources.displayMetrics.density
                layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (44 * d).toInt())
                    .apply { marginStart = (8 * d).toInt() }
            })
        override fun onBindViewHolder(h: VH, i: Int) {
            h.t.text = items[i]
            h.t.isSelected = items[i] == group
            h.t.setOnClickListener {
                val old = items.indexOf(group)
                group = items[h.bindingAdapterPosition.takeIf { it >= 0 } ?: return@setOnClickListener]
                notifyItemChanged(old, 0); notifyItemChanged(items.indexOf(group), 0)
                showChannels()
                ui.channels.scrollToPosition(0)
            }
        }
    }

    inner class ChannelAdapter : RecyclerView.Adapter<ChannelAdapter.VH>() {
        inner class VH(val b: ItemChannelBinding) : RecyclerView.ViewHolder(b.root)
        private var items: List<Channel> = emptyList()
        // Skipping identical lists keeps the remote's focus where it was.
        fun submit(l: List<Channel>) {
            if (l != items) { items = l; notifyDataSetChanged() } else notifyItemRangeChanged(0, l.size, 0)
        }
        override fun getItemCount() = items.size
        override fun onCreateViewHolder(p: ViewGroup, type: Int) =
            VH(ItemChannelBinding.inflate(LayoutInflater.from(p.context), p, false))
        override fun onBindViewHolder(h: VH, i: Int) {
            val c = items[i]
            h.b.name.text = c.name
            h.b.group.text = c.group
            h.b.initial.text = c.name.take(1).uppercase()
            h.b.initial.visibility = View.VISIBLE
            h.b.logo.dispose()
            h.b.logo.setImageDrawable(null)
            if (c.logo.isNotEmpty()) h.b.logo.load(c.logo) {
                listener(onSuccess = { _, _ -> h.b.initial.visibility = View.INVISIBLE })
            }
            h.b.star.visibility = if (store.isFavorite(c)) View.VISIBLE else View.GONE
            h.b.root.setOnClickListener { open(c, items) }
            h.b.root.setOnLongClickListener {
                toast(if (store.toggleFavorite(c)) "Added to favorites" else "Removed from favorites")
                showChannels(); true
            }
        }
    }

    companion object {
        /** Official channel pages. They open in the YouTube app. */
        val YOUTUBE_CHANNELS = listOf(
            "Geo News" to "geonews",
            "ARY News" to "ArynewsTvofficial",
            "SAMAA TV" to "samaatv",
            "Dunya News" to "DunyanewsOfficial",
            "Express News" to "ExpressNewspkofficial",
            "HUM News" to "HUMNewsPakistan",
        ).map { (n, h) -> Channel(n, "https://www.youtube.com/@$h/live", YOUTUBE) }
    }
}
