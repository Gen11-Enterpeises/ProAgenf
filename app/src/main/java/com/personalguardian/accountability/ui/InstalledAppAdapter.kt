package com.personalguardian.accountability.ui

import android.graphics.drawable.Drawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.personalguardian.accountability.databinding.ItemAppRowBinding
import com.personalguardian.accountability.util.Constants

data class InstalledAppRow(
    val packageName: String,
    val label: String,
    val icon: Drawable?,
    var isMonitored: Boolean,
    var classifyContent: Boolean = false
)

class InstalledAppAdapter(
    private val onToggleMonitored: (InstalledAppRow, Boolean) -> Unit,
    private val onToggleClassify: (InstalledAppRow, Boolean) -> Unit
) : RecyclerView.Adapter<InstalledAppAdapter.ViewHolder>() {

    private val items = mutableListOf<InstalledAppRow>()
    private var filtered = mutableListOf<InstalledAppRow>()

    fun submit(newItems: List<InstalledAppRow>) {
        items.clear()
        items.addAll(newItems.sortedBy { it.label.lowercase() })
        filtered = items.toMutableList()
        notifyDataSetChanged()
    }

    fun filter(query: String) {
        filtered = if (query.isBlank()) {
            items.toMutableList()
        } else {
            items.filter { it.label.contains(query, ignoreCase = true) }.toMutableList()
        }
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemAppRowBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(filtered[position])
    }

    override fun getItemCount(): Int = filtered.size

    inner class ViewHolder(private val binding: ItemAppRowBinding) :
        RecyclerView.ViewHolder(binding.root) {
        fun bind(row: InstalledAppRow) {
            binding.appLabel.text = row.label
            binding.appIcon.setImageDrawable(row.icon)

            binding.appSwitch.setOnCheckedChangeListener(null)
            binding.appSwitch.isChecked = row.isMonitored
            binding.appSwitch.setOnCheckedChangeListener { _, checked ->
                row.isMonitored = checked
                onToggleMonitored(row, checked)
                updateClassifyRowVisibility(row)
            }

            binding.classifySwitch.setOnCheckedChangeListener(null)
            binding.classifySwitch.isChecked = row.classifyContent
            binding.classifySwitch.setOnCheckedChangeListener { _, checked ->
                row.classifyContent = checked
                onToggleClassify(row, checked)
            }

            updateClassifyRowVisibility(row)
        }

        private fun updateClassifyRowVisibility(row: InstalledAppRow) {
            // Messaging/browser apps never get a classify toggle at all — not a
            // default, a floor. See Constants.NEVER_CLASSIFY_PACKAGES.
            val eligible = row.packageName !in Constants.NEVER_CLASSIFY_PACKAGES
            binding.classifyRow.visibility = if (row.isMonitored && eligible) View.VISIBLE else View.GONE
        }
    }
}
