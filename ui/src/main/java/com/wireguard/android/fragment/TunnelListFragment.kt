/*
 * Copyright © 2017-2025 WireGuard LLC. All Rights Reserved.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.wireguard.android.fragment

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.PersistableBundle
import android.text.InputType
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.PopupMenu
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.google.zxing.qrcode.QRCodeReader
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.wireguard.android.Application
import com.wireguard.android.R
import com.wireguard.android.activity.BaseActivity
import com.wireguard.android.activity.SettingsActivity
import com.wireguard.android.activity.TunnelCreatorActivity
import com.wireguard.android.backend.Tunnel
import com.wireguard.android.connection.ConnectionViewModel
import com.wireguard.android.connection.HostPingViewModel
import com.wireguard.android.model.ConfigMetadataStore
import com.wireguard.android.model.ObservableTunnel
import com.wireguard.android.updater.SnackbarUpdateShower
import com.wireguard.android.util.AdminKnobs
import com.wireguard.android.util.ErrorMessages
import com.wireguard.android.util.QrCodeFromFileScanner
import com.wireguard.android.util.SubscriptionImporter
import com.wireguard.android.util.TunnelImporter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * The Configs screen: import, filter, select, edit, share and delete tunnels.
 */
class TunnelListFragment : BaseFragment() {
    private enum class Filter { ALL, SUBSCRIPTION }

    private data class Row(
        val tunnel: ObservableTunnel,
        val name: String,
        val label: String,
        var endpoint: String = "",
        var host: String = ""
    )

    private data class Group(val subscription: Boolean, val count: Int, val info: String)

    private val hostPing: HostPingViewModel by activityViewModels()
    private var allRows: List<Row> = emptyList()
    private val collapsed = HashSet<Boolean>()
    private var sortByPing = false

    private val connection: ConnectionViewModel by activityViewModels()
    private val snackbarUpdateShower = SnackbarUpdateShower(this)
    private val adapter = ConfigAdapter()
    private val marked = LinkedHashSet<ObservableTunnel>()
    private var filter = Filter.ALL
    private var root: View? = null
    private var backCallback: OnBackPressedCallback? = null

    private val fileImport = registerForActivityResult(ActivityResultContracts.GetContent()) { data ->
        if (data == null) return@registerForActivityResult
        val activity = activity ?: return@registerForActivityResult
        val contentResolver = activity.contentResolver ?: return@registerForActivityResult
        activity.lifecycleScope.launch {
            if (QrCodeFromFileScanner.validContentType(contentResolver, data)) {
                try {
                    val result = QrCodeFromFileScanner(contentResolver, QRCodeReader()).scan(data)
                    TunnelImporter.importTunnel(parentFragmentManager, result.text) { showMessage(it) }
                } catch (e: Exception) {
                    val message = Application.get().resources.getString(R.string.import_error, ErrorMessages[e])
                    Log.e(TAG, message, e)
                    showMessage(message)
                }
            } else {
                TunnelImporter.importTunnel(contentResolver, data) { showMessage(it) }
            }
        }
    }

    private val qrImport = registerForActivityResult(ScanContract()) { result ->
        val qrCode = result.contents
        val activity = activity
        if (qrCode != null && activity != null) {
            activity.lifecycleScope.launch {
                TunnelImporter.importTunnel(parentFragmentManager, qrCode) { showMessage(it) }
            }
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val view = inflater.inflate(R.layout.configs_fragment, container, false)
        root = view
        filter = Filter.values().getOrElse(savedInstanceState?.getInt(KEY_FILTER) ?: 0) { Filter.ALL }

        view.findViewById<RecyclerView>(R.id.config_list).apply {
            layoutManager = LinearLayoutManager(context)
            adapter = this@TunnelListFragment.adapter
            itemAnimator = null
        }
        view.findViewById<View>(R.id.config_add).setOnClickListener { showMenu(it, R.menu.config_add) }
        view.findViewById<View>(R.id.config_scan).apply {
            val hasCamera = context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
            visibility = if (hasCamera) View.VISIBLE else View.GONE
            setOnClickListener { scanQrCode() }
        }
        view.findViewById<View>(R.id.config_ping_all).setOnClickListener { pingRows(allRows) }
        view.findViewById<View>(R.id.config_settings).setOnClickListener {
            startActivity(Intent(requireContext(), SettingsActivity::class.java))
        }
        view.findViewById<TextView>(R.id.config_sort).apply {
            sortByPing = savedInstanceState?.getBoolean(KEY_SORT) == true
            setText(if (sortByPing) R.string.eg_ping else R.string.eg_sort_name)
            setOnClickListener { showMenu(it, R.menu.config_sort) }
        }
        view.findViewById<View>(R.id.filter_all).setOnClickListener { applyFilter(Filter.ALL) }
        view.findViewById<View>(R.id.filter_subscription).setOnClickListener { applyFilter(Filter.SUBSCRIPTION) }
        view.findViewById<View>(R.id.selection_close).setOnClickListener { clearSelection() }
        view.findViewById<View>(R.id.selection_all).setOnClickListener {
            marked.addAll(allRows.map { it.tunnel })
            updateSelectionBar()
        }
        view.findViewById<View>(R.id.selection_delete).setOnClickListener { confirmDelete(marked.toList()) }

        backCallback = requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, false) { clearSelection() }
        snackbarUpdateShower.attach(view, null)
        return view
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                // Reload rows when the set of configs changes, and on return from the editor.
                launch { hostPing.results.collect { publish() } }
                launch { connection.state.map { it.names }.distinctUntilChanged().collectLatest { reload() } }
                launch {
                    connection.state
                        .map { Triple(it.active, it.selected, it.ping) }
                        .distinctUntilChanged()
                        .collectLatest {
                            adapter.notifyDataSetChanged()
                        }
                }
            }
        }
    }

    override fun onDestroyView() {
        root = null
        backCallback = null
        super.onDestroyView()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(KEY_FILTER, filter.ordinal)
        outState.putBoolean(KEY_SORT, sortByPing)
        super.onSaveInstanceState(outState)
    }

    override fun onSelectedTunnelChanged(oldTunnel: ObservableTunnel?, newTunnel: ObservableTunnel?) {
        adapter.notifyDataSetChanged()
    }

    fun clearSelection() {
        if (marked.isEmpty()) return
        marked.clear()
        updateSelectionBar()
    }

    private fun applyFilter(value: Filter) {
        filter = value
        clearSelection()
        viewLifecycleOwner.lifecycleScope.launch { reload() }
    }

    private suspend fun reload() {
        val view = root ?: return
        val tunnels = Application.getTunnelManager().getTunnels().toList()
        val subscriptions = tunnels.count { ConfigMetadataStore.isFromSubscription(it.name) }
        allRows = tunnels.filter {
            filter == Filter.ALL || ConfigMetadataStore.isFromSubscription(it.name)
        }.map { Row(it, it.name, ConfigMetadataStore.displayName(it.name)) }

        listOf(
            Triple(R.id.filter_all, Filter.ALL, getString(R.string.eg_filter_all, tunnels.size)),
            Triple(R.id.filter_subscription, Filter.SUBSCRIPTION, getString(R.string.eg_filter_subscription, subscriptions))
        ).forEach { (id, value, label) ->
            view.findViewById<TextView>(id).apply {
                text = label
                isSelected = filter == value
            }
        }
        view.findViewById<View>(R.id.config_empty).visibility = if (allRows.isEmpty()) View.VISIBLE else View.GONE
        marked.retainAll(tunnels.toSet())
        publish()
        updateSelectionBar()

        allRows.forEach { row ->
            try {
                val endpoint = row.tunnel.getConfigAsync().peers.firstNotNullOfOrNull { it.endpoint.orElse(null) }
                row.host = endpoint?.host.orEmpty()
                row.endpoint = endpoint?.let { mask(it.host) } ?: getString(R.string.eg_no_endpoint)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Unable to read a configuration", e)
                row.endpoint = getString(R.string.eg_unreadable)
            }
        }
        adapter.notifyDataSetChanged()
    }

    /** Builds the visible list: a card per source followed by its configurations. */
    private fun publish() {
        val results = hostPing.results.value
        val items = ArrayList<Any>()
        allRows.groupBy { ConfigMetadataStore.isFromSubscription(it.name) }.toSortedMap().forEach { (subscription, rows) ->
            val info = if (subscription)
                rows.firstNotNullOfOrNull { ConfigMetadataStore.subscriptionUrl(it.name) }
                    ?.let { Uri.parse(it).host }?.let { mask(it) }
            else null
            items.add(Group(subscription, rows.size, info ?: getString(R.string.eg_no_information)))
            if (subscription !in collapsed)
                items.addAll(
                    if (sortByPing) rows.sortedBy { row -> results[row.name]?.takeIf { it >= 0 } ?: Long.MAX_VALUE }
                    else rows
                )
        }
        adapter.items = items
    }

    private fun mask(host: String) = if (host.length > 10) "${host.take(4)}****${host.takeLast(4)}" else host

    private fun pingRows(rows: List<Row>) {
        rows.filter { it.host.isNotEmpty() }.forEach { hostPing.ping(it.name, it.host) }
    }

    private fun updateSelectionBar() {
        val view = root ?: return
        val selecting = marked.isNotEmpty()
        view.findViewById<View>(R.id.selection_bar).visibility = if (selecting) View.VISIBLE else View.GONE
        view.findViewById<View>(R.id.config_header).visibility = if (selecting) View.GONE else View.VISIBLE
        if (selecting)
            view.findViewById<TextView>(R.id.selection_count).text =
                resources.getQuantityString(R.plurals.delete_title, marked.size, marked.size)
        backCallback?.isEnabled = selecting
        adapter.notifyDataSetChanged()
    }

    private fun toggleMark(tunnel: ObservableTunnel) {
        if (!marked.remove(tunnel)) marked.add(tunnel)
        updateSelectionBar()
    }

    private fun scanQrCode() {
        qrImport.launch(
            ScanOptions().setOrientationLocked(false).setBeepEnabled(false).setPrompt(getString(R.string.qr_code_hint))
        )
    }

    private fun showMenu(anchor: View, menu: Int) {
        PopupMenu(anchor.context, anchor).apply {
            inflate(menu)
            if (menu == R.menu.config_more && AdminKnobs.disableConfigExport)
                this.menu.removeItem(R.id.menu_export)
            setOnMenuItemClickListener {
                when (it.itemId) {
                    R.id.menu_qr -> scanQrCode()
                    R.id.menu_clipboard -> importClipboard()
                    R.id.menu_file -> fileImport.launch("*/*")
                    R.id.menu_subscription -> showSubscriptionDialog()
                    R.id.menu_wireguard -> startActivity(Intent(requireActivity(), TunnelCreatorActivity::class.java))
                    R.id.menu_restart -> restartService()
                    R.id.menu_delete_all -> confirmDelete(allRows.map { row -> row.tunnel })
                    R.id.menu_sort_ping, R.id.menu_sort_name -> {
                        sortByPing = it.itemId == R.id.menu_sort_ping
                        root?.findViewById<TextView>(R.id.config_sort)
                            ?.setText(if (sortByPing) R.string.eg_ping else R.string.eg_sort_name)
                        publish()
                    }
                    R.id.menu_delete_duplicates -> deleteDuplicates()
                    R.id.menu_delete_invalid -> deleteInvalid()
                    R.id.menu_export -> confirmExport()
                    R.id.menu_find -> findSelected()
                    R.id.menu_update -> updateSubscriptions()
                }
                true
            }
            show()
        }
    }

    private fun importClipboard() {
        val clipboard = requireContext().getSystemService(ClipboardManager::class.java)
        val text = clipboard.primaryClip?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)?.coerceToText(requireContext())?.toString()?.trim().orEmpty()
        when {
            text.isEmpty() -> showMessage(getString(R.string.eg_clipboard_empty))
            text.startsWith("https://", ignoreCase = true) -> importSubscriptions(listOf(text))
            text.startsWith("[Interface]", ignoreCase = true) ->
                TunnelImporter.importTunnel(parentFragmentManager, text) { showMessage(it) }
            else -> showMessage(getString(R.string.eg_clipboard_unsupported))
        }
    }

    private fun importSubscriptions(urls: List<String>) {
        requireActivity().lifecycleScope.launch {
            val app = Application.get()
            var imported = 0
            var skipped = 0
            var failure: Exception? = null
            for (url in urls) {
                try {
                    val result = SubscriptionImporter.importSubscription(url)
                    imported += result.imported
                    skipped += result.skipped
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Subscription import failed", e)
                    failure = e
                }
            }
            val error = failure
            showMessage(
                when {
                    error != null -> app.getString(R.string.import_error, error.message ?: ErrorMessages[error])
                    skipped == 0 -> app.getString(R.string.subscription_import_success, imported)
                    else -> app.getString(R.string.subscription_import_partial, imported, skipped)
                }
            )
            connection.refresh()
            reload()
        }
    }

    private fun updateSubscriptions() {
        viewLifecycleOwner.lifecycleScope.launch {
            val urls = Application.getTunnelManager().getTunnels()
                .mapNotNull { ConfigMetadataStore.subscriptionUrl(it.name) }.distinct()
            if (urls.isEmpty()) showMessage(getString(R.string.eg_no_subscription))
            else importSubscriptions(urls)
        }
    }

    private fun restartService() {
        val active = connection.state.value.active
        if (active == null) {
            showMessage(getString(R.string.eg_not_running))
            return
        }
        requireActivity().lifecycleScope.launch {
            try {
                active.setStateAsync(Tunnel.State.DOWN)
                active.setStateAsync(Tunnel.State.UP)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                showMessage(ErrorMessages[e])
            }
            connection.refresh()
        }
    }

    /** Keeps one copy of each identical configuration, preferring the running or selected one. */
    private fun deleteDuplicates() {
        viewLifecycleOwner.lifecycleScope.launch {
            val seen = HashSet<String>()
            val duplicates = Application.getTunnelManager().getTunnels().toList()
                .sortedByDescending { if (it === connection.state.value.active) 2 else if (it === selectedTunnel) 1 else 0 }
                .filter { tunnel -> readText(tunnel)?.let { !seen.add(it) } == true }
            if (duplicates.isEmpty()) showMessage(getString(R.string.eg_nothing_to_delete))
            else confirmDelete(duplicates)
        }
    }

    private fun deleteInvalid() {
        viewLifecycleOwner.lifecycleScope.launch {
            val invalid = Application.getTunnelManager().getTunnels().toList().filter { readText(it) == null }
            if (invalid.isEmpty()) showMessage(getString(R.string.eg_nothing_to_delete))
            else confirmDelete(invalid)
        }
    }

    private suspend fun readText(tunnel: ObservableTunnel): String? = try {
        tunnel.getConfigAsync().toWgQuickString()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "Unable to read a configuration", e)
        null
    }

    private fun confirmExport() {
        val tunnels = allRows.map { it.tunnel }
        if (AdminKnobs.disableConfigExport || tunnels.isEmpty()) return
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.eg_export_title)
            .setMessage(R.string.eg_share_warning)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.eg_copy) { _, _ ->
                viewLifecycleOwner.lifecycleScope.launch {
                    val texts = tunnels.mapNotNull { tunnel -> readText(tunnel)?.let { "# ${tunnel.name}\n$it" } }
                    val clip = ClipData.newPlainText("WireGuard", texts.joinToString("\n"))
                    clip.description.extras = PersistableBundle().apply {
                        putBoolean("android.content.extra.IS_SENSITIVE", true)
                    }
                    requireContext().getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
                    showMessage(getString(R.string.eg_exported, texts.size))
                }
            }
            .show()
    }

    private fun findSelected() {
        val selected = selectedTunnel
        if (selected == null) {
            showMessage(getString(R.string.eg_select_config))
            return
        }
        viewLifecycleOwner.lifecycleScope.launch {
            filter = Filter.ALL
            collapsed.clear()
            reload()
            val index = adapter.items.indexOfFirst { it is Row && it.tunnel === selected }
            if (index >= 0) root?.findViewById<RecyclerView>(R.id.config_list)?.scrollToPosition(index)
        }
    }

    private fun showSubscriptionDialog() {
        val input = EditText(requireContext()).apply {
            hint = getString(R.string.subscription_url_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine(true)
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.import_subscription_title)
            .setMessage(R.string.import_subscription_description)
            .setView(input)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.import_subscription_action) { _, _ ->
                val url = input.text.toString().trim()
                if (url.isBlank()) {
                    showMessage(getString(R.string.subscription_url_required))
                    return@setPositiveButton
                }
                importSubscriptions(listOf(url))
            }
            .show()
    }

    private fun edit(tunnel: ObservableTunnel) {
        startActivity(
            Intent(requireContext(), TunnelCreatorActivity::class.java)
                .putExtra(BaseActivity.KEY_SELECTED_TUNNEL, tunnel.name)
        )
    }

    private fun confirmShare(tunnel: ObservableTunnel) {
        if (AdminKnobs.disableConfigExport) return
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.eg_share_title)
            .setMessage(R.string.eg_share_warning)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.eg_share) { _, _ ->
                lifecycleScope.launch {
                    try {
                        val send = Intent(Intent.ACTION_SEND)
                            .setType("text/plain")
                            .putExtra(Intent.EXTRA_TEXT, tunnel.getConfigAsync().toWgQuickString())
                        startActivity(Intent.createChooser(send, tunnel.name))
                    } catch (e: Exception) {
                        showMessage(ErrorMessages[e])
                    }
                }
            }
            .show()
    }

    private fun confirmDelete(tunnels: List<ObservableTunnel>) {
        if (tunnels.isEmpty()) return
        val message = if (tunnels.size == 1)
            getString(R.string.eg_delete_one, ConfigMetadataStore.displayName(tunnels[0].name))
        else
            getString(R.string.eg_delete_many, tunnels.size)
        MaterialAlertDialogBuilder(requireContext())
            .setMessage(message)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.delete) { _, _ -> delete(tunnels) }
            .show()
    }

    private fun delete(tunnels: List<ObservableTunnel>) {
        clearSelection()
        requireActivity().lifecycleScope.launch {
            var deleted = 0
            var failure: Throwable? = null
            for (tunnel in tunnels) {
                try {
                    tunnel.deleteAsync()
                    deleted++
                    if (selectedTunnel === tunnel) selectedTunnel = null
                } catch (e: Throwable) {
                    Log.e(TAG, "Unable to delete a configuration", e)
                    failure = e
                }
            }
            val resources = Application.get().resources
            val error = failure
            showMessage(
                if (error == null) resources.getQuantityString(R.plurals.delete_success, deleted, deleted)
                else resources.getQuantityString(R.plurals.delete_error, tunnels.size - deleted, tunnels.size - deleted, ErrorMessages[error])
            )
            connection.refresh()
        }
    }

    private fun showMessage(message: CharSequence) {
        val view = root ?: return
        Snackbar.make(view, message, Snackbar.LENGTH_LONG).show()
    }

    private inner class ConfigAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        var items: List<Any> = emptyList()
            set(value) {
                field = value
                notifyDataSetChanged()
            }

        override fun getItemCount() = items.size

        override fun getItemViewType(position: Int) = if (items[position] is Group) R.layout.config_group else R.layout.config_row

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val view = LayoutInflater.from(parent.context).inflate(viewType, parent, false)
            view.clipToOutline = true
            return if (viewType == R.layout.config_group) GroupHolder(view) else ConfigHolder(view)
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            when (val item = items[position]) {
                is Group -> bindGroup(holder as GroupHolder, item)
                is Row -> bindRow(holder as ConfigHolder, item)
            }
        }

        private fun bindGroup(holder: GroupHolder, group: Group) {
            holder.title.text = getString(
                if (group.subscription) R.string.eg_filter_subscription else R.string.eg_filter_local, group.count
            )
            holder.info.text = group.info
            holder.chevron.rotation = if (group.subscription in collapsed) -90f else 0f
            holder.itemView.setOnClickListener {
                if (!collapsed.remove(group.subscription)) collapsed.add(group.subscription)
                publish()
            }
            holder.ping.setOnClickListener {
                pingRows(allRows.filter { ConfigMetadataStore.isFromSubscription(it.name) == group.subscription })
            }
            holder.more.setOnClickListener { showMenu(it, R.menu.config_more) }
        }

        private fun bindRow(holder: ConfigHolder, row: Row) {
            val tunnel = row.tunnel
            val selecting = marked.isNotEmpty()
            val isActive = connection.state.value.active === tunnel
            val highlighted = if (selecting) tunnel in marked else selectedTunnel === tunnel
            val context = holder.itemView.context

            holder.itemView.isActivated = highlighted
            holder.itemView.setOnClickListener { if (marked.isEmpty()) selectedTunnel = tunnel else toggleMark(tunnel) }
            holder.itemView.setOnLongClickListener {
                toggleMark(tunnel)
                true
            }
            holder.protocol.setTextColor(context.getColor(if (highlighted) R.color.eg_bg else R.color.eg_text_muted))
            holder.name.text = row.label
            holder.endpoint.text = row.endpoint
            val result = hostPing.results.value[row.name]
            holder.status.text = when {
                result == HostPingViewModel.RUNNING -> "…"
                result == HostPingViewModel.FAILED -> "—"
                result != null -> getString(R.string.eg_ping_result, result)
                isActive -> getString(R.string.eg_active)
                else -> ""
            }
            holder.status.visibility = if (holder.status.text.isEmpty()) View.GONE else View.VISIBLE
            holder.actions.visibility = if (selecting) View.GONE else View.VISIBLE
            holder.edit.setOnClickListener { edit(tunnel) }
            holder.share.visibility = if (AdminKnobs.disableConfigExport) View.GONE else View.VISIBLE
            holder.share.setOnClickListener { confirmShare(tunnel) }
            holder.delete.setOnClickListener { confirmDelete(listOf(tunnel)) }
        }
    }

    private class GroupHolder(view: View) : RecyclerView.ViewHolder(view) {
        val chevron: View = view.findViewById(R.id.group_chevron)
        val title: TextView = view.findViewById(R.id.group_title)
        val info: TextView = view.findViewById(R.id.group_info)
        val ping: View = view.findViewById(R.id.group_ping)
        val more: View = view.findViewById(R.id.group_more)
    }

    private class ConfigHolder(view: View) : RecyclerView.ViewHolder(view) {
        val protocol: TextView = view.findViewById(R.id.row_protocol)
        val name: TextView = view.findViewById(R.id.row_name)
        val endpoint: TextView = view.findViewById(R.id.row_endpoint)
        val status: TextView = view.findViewById(R.id.row_status)
        val actions: View = view.findViewById(R.id.row_actions)
        val edit: View = view.findViewById(R.id.row_edit)
        val share: View = view.findViewById(R.id.row_share)
        val delete: View = view.findViewById(R.id.row_delete)
    }

    private companion object {
        const val TAG = "ElevenGuard/Configs"
        const val KEY_FILTER = "filter"
        const val KEY_SORT = "sort_by_ping"
    }
}
