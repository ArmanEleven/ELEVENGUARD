/*
 * Copyright © 2026 ELEVENGUARD contributors.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.wireguard.android.fragment

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.wireguard.android.backend.xray.XrayProfile

/** Compact list rows for imported V2Ray/Xray profiles. */
class XrayProfileAdapter(
    private val onClick: (XrayProfile) -> Unit,
    private val onLongClick: (XrayProfile) -> Unit
) : RecyclerView.Adapter<XrayProfileAdapter.ProfileViewHolder>() {
    private var profiles: List<XrayProfile> = emptyList()

    fun submitProfiles(items: List<XrayProfile>) {
        profiles = items
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = profiles.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ProfileViewHolder {
        val context = parent.context
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(11), dp(12), dp(11))
            background = GradientDrawable().apply {
                setColor(Color.rgb(22, 22, 22))
                setStroke(dp(1), Color.rgb(48, 48, 48))
                cornerRadius = dp(13).toFloat()
            }
            layoutParams = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(dp(4), dp(4), dp(4), dp(4))
            }
        }
        val protocol = TextView(context).apply {
            setTextColor(Color.WHITE)
            textSize = 9f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(7), dp(7), dp(7), dp(7))
            background = GradientDrawable().apply {
                setColor(Color.rgb(22, 119, 255))
                cornerRadius = dp(7).toFloat()
            }
            minWidth = dp(48)
        }
        val textColumn = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val name = TextView(context).apply {
            setTextColor(Color.WHITE)
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        val endpoint = TextView(context).apply {
            setTextColor(Color.rgb(155, 155, 155))
            textSize = 11f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, dp(4), 0, 0)
        }
        textColumn.addView(name)
        textColumn.addView(endpoint)
        root.addView(protocol, LinearLayout.LayoutParams(dp(52), dp(38)))
        root.addView(textColumn)
        return ProfileViewHolder(root, protocol, name, endpoint)
    }

    override fun onBindViewHolder(holder: ProfileViewHolder, position: Int) {
        val profile = profiles[position]
        holder.protocol.text = profile.protocol.uppercase()
        holder.name.text = profile.name
        holder.endpoint.text = "${profile.server}:${profile.port}"
        holder.itemView.setOnClickListener { onClick(profile) }
        holder.itemView.setOnLongClickListener {
            onLongClick(profile)
            true
        }
    }

    class ProfileViewHolder(
        itemView: View,
        val protocol: TextView,
        val name: TextView,
        val endpoint: TextView
    ) : RecyclerView.ViewHolder(itemView)

    private fun View.dp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()
}
