/*
 * Copyright © 2026 ELEVENGUARD contributors.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.wireguard.android.fragment

import android.content.Context
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.card.MaterialCardView
import com.google.android.material.snackbar.Snackbar
import com.wireguard.android.R
import com.wireguard.android.util.SubscriptionImporter
import com.wireguard.android.util.SubscriptionRecord
import com.wireguard.android.util.SubscriptionStore
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.net.URI
import java.text.DateFormat
import java.util.Date

class SubscriptionsFragment : Fragment() {
    private var rootView: View? = null
    private var recordsContainer: LinearLayout? = null
    private var emptyView: View? = null
    private var countView: TextView? = null
    private var addButton: TextView? = null
    private var collectJob: Job? = null
    private var importJob: Job? = null
    private var refreshingId: String? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        return inflater.inflate(R.layout.subscriptions_fragment, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        rootView = view
        recordsContainer = view.findViewById(R.id.subscription_records)
        emptyView = view.findViewById(R.id.subscription_empty)
        countView = view.findViewById(R.id.subscription_count)
        addButton = view.findViewById(R.id.subscription_add_button)
        addButton?.setOnClickListener { showAddDialog() }

        collectJob?.cancel()
        collectJob = viewLifecycleOwner.lifecycleScope.launch {
            SubscriptionStore.records.collect(::renderRecords)
        }
    }

    /** Called by the activity's shared Add action while the Subscriptions tab is selected. */
    fun addSubscription() {
        if (isAdded && view != null) showAddDialog()
    }

    private fun showAddDialog() {
        val input = EditText(requireContext()).apply {
            hint = "https://provider.example/subscription"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine(true)
        }
        AlertDialog.Builder(requireContext())
            .setTitle("Add subscription")
            .setMessage("Paste a provider URL. ELEVENGUARD imports the WireGuard profiles it exposes.")
            .setView(input)
            .setNegativeButton("CANCEL", null)
            .setPositiveButton("IMPORT") { _, _ ->
                val rawUrl = input.text.toString().trim()
                if (rawUrl.isBlank()) {
                    showMessage("Enter a subscription URL first.")
                } else {
                    importOrRefresh(rawUrl)
                }
            }
            .show()
    }

    private fun importOrRefresh(rawUrl: String, refreshId: String? = null) {
        if (importJob?.isActive == true) {
            showMessage("Another subscription update is already running.")
            return
        }

        val normalizedUrl = try {
            val uri = URI(rawUrl).normalize()
            require(uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank())
            require(uri.userInfo == null)
            uri.toString()
        } catch (_: Exception) {
            showMessage("Enter a valid HTTPS subscription URL.")
            return
        }

        importJob = viewLifecycleOwner.lifecycleScope.launch {
            setImporting(true)
            refreshingId = refreshId
            try {
                val previous = SubscriptionStore.records.first()
                    .firstOrNull { it.url == normalizedUrl }
                val result = SubscriptionImporter.importSubscription(
                    normalizedUrl,
                    previous?.profileNames.orEmpty()
                )
                SubscriptionStore.upsert(
                    url = normalizedUrl,
                    name = previous?.name ?: subscriptionDisplayName(normalizedUrl),
                    profileNames = result.profileNames
                )

                val message = when {
                    result.skipped == 0 ->
                        "Updated ${result.imported} WireGuard profile(s)."
                    else ->
                        "Updated ${result.imported}; skipped ${result.skipped} profile(s)."
                }
                showMessage(message)
            } catch (error: Exception) {
                // Avoid logging the raw URL: provider links may contain private access tokens.
                android.util.Log.w(TAG, "Subscription import failed (${error.javaClass.simpleName})")
                showMessage(error.message?.take(160) ?: "Subscription update failed.")
            } finally {
                refreshingId = null
                setImporting(false)
            }
        }
    }

    private fun subscriptionDisplayName(url: String): String {
        return try {
            URI(url).host?.removePrefix("www.") ?: "WireGuard subscription"
        } catch (_: Exception) {
            "WireGuard subscription"
        }
    }

    private fun renderRecords(records: List<SubscriptionRecord>) {
        val container = recordsContainer ?: return
        container.removeAllViews()
        countView?.text = if (records.size == 1) "1 SAVED" else "${records.size} SAVED"
        emptyView?.visibility = if (records.isEmpty()) View.VISIBLE else View.GONE

        records.forEach { record ->
            container.addView(createRecordCard(record))
        }
    }

    private fun createRecordCard(record: SubscriptionRecord): View {
        val context = requireContext()
        val card = MaterialCardView(context).apply {
            radius = dp(context, 19).toFloat()
            cardElevation = 0f
            setCardBackgroundColor(ContextCompat.getColor(context, R.color.eleven_surface))
            strokeColor = ContextCompat.getColor(context, R.color.eleven_stroke)
            strokeWidth = dp(context, 1)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(context, 11)
            }
        }

        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 16), dp(context, 15), dp(context, 16), dp(context, 15))
        }
        card.addView(content)

        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(context).apply {
            text = record.name
            setTextColor(ContextCompat.getColor(context, R.color.elev_text_primary))
            textSize = 14f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val profileCount = TextView(context).apply {
            text = if (record.profileCount == 1) "1 PROFILE" else "${record.profileCount} PROFILES"
            setTextColor(ContextCompat.getColor(context, R.color.eleven_accent))
            textSize = 9f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        header.addView(title)
        header.addView(profileCount)
        content.addView(header)

        val host = TextView(context).apply {
            text = subscriptionDisplayName(record.url)
            setTextColor(ContextCompat.getColor(context, R.color.elev_text_muted))
            textSize = 11f
            maxLines = 1
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(context, 6) }
        }
        content.addView(host)

        val updated = TextView(context).apply {
            val formatted = DateFormat.getDateTimeInstance(
                DateFormat.MEDIUM,
                DateFormat.SHORT
            ).format(Date(record.updatedAtMillis))
            text = "Last updated · $formatted"
            setTextColor(ContextCompat.getColor(context, R.color.elev_text_muted))
            textSize = 10f
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(context, 4) }
        }
        content.addView(updated)

        val actions = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(context, 12) }
        }

        val copy = actionText(context, "COPY LINK").apply {
            setOnClickListener {
                val clipboard = ContextCompat.getSystemService(
                    context,
                    android.content.ClipboardManager::class.java
                )
                clipboard?.setPrimaryClip(
                    android.content.ClipData.newPlainText("Subscription URL", record.url)
                )
                showMessage("Subscription URL copied.")
            }
        }
        val remove = actionText(context, "REMOVE").apply {
            setTextColor(ContextCompat.getColor(context, R.color.elev_text_muted))
            setOnClickListener { confirmRemove(record) }
        }
        val refresh = actionText(
            context,
            if (refreshingId == record.id) "UPDATING…" else "REFRESH"
        ).apply {
            setTextColor(ContextCompat.getColor(context, R.color.eleven_accent))
            isEnabled = refreshingId != record.id && importJob?.isActive != true
            setOnClickListener { importOrRefresh(record.url, record.id) }
        }

        actions.addView(copy, actionParams(context))
        actions.addView(remove, actionParams(context))
        actions.addView(refresh, actionParams(context))
        content.addView(actions)

        return card
    }

    private fun actionText(context: Context, label: String): TextView {
        return TextView(context).apply {
            text = label
            gravity = Gravity.CENTER
            textSize = 9f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.elev_text_primary))
            setPadding(dp(context, 10), dp(context, 9), dp(context, 10), dp(context, 9))
            background = ContextCompat.getDrawable(context, R.drawable.bg_eleven_chip)
            isClickable = true
            isFocusable = true
        }
    }

    private fun actionParams(context: Context) = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT,
        dp(context, 34)
    ).apply { marginStart = dp(context, 6) }

    private fun confirmRemove(record: SubscriptionRecord) {
        AlertDialog.Builder(requireContext())
            .setTitle("Remove saved subscription?")
            .setMessage(
                "This removes the saved source only. Its imported WireGuard profiles stay in your server list."
            )
            .setNegativeButton("CANCEL", null)
            .setPositiveButton("REMOVE") { _, _ ->
                viewLifecycleOwner.lifecycleScope.launch {
                    SubscriptionStore.remove(record.id)
                    showMessage("Subscription removed. Imported profiles were kept.")
                }
            }
            .show()
    }

    private fun setImporting(importing: Boolean) {
        addButton?.isEnabled = !importing
        addButton?.alpha = if (importing) 0.55f else 1f
        recordsContainer?.let { container ->
            for (index in 0 until container.childCount) {
                container.getChildAt(index).isEnabled = !importing
            }
        }
    }

    private fun showMessage(message: String) {
        val root = rootView
        if (root != null) {
            Snackbar.make(root, message, Snackbar.LENGTH_LONG).show()
        }
    }

    override fun onDestroyView() {
        collectJob?.cancel()
        collectJob = null
        importJob?.cancel()
        importJob = null
        rootView = null
        recordsContainer = null
        emptyView = null
        countView = null
        addButton = null
        super.onDestroyView()
    }

    private fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

    companion object {
        private const val TAG = "ELEVENGUARD/Subscriptions"
    }
}
