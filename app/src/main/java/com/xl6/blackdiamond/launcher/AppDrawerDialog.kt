package com.xl6.blackdiamond.launcher

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.util.Locale

data class AppEntry(val label: String, val packageName: String, val icon: Drawable)

class AppDrawerDialog(
    context: Context,
    private val prefs: LauncherPrefs
) : Dialog(context, android.R.style.Theme_Black_NoTitleBar_Fullscreen) {

    private var allApps: List<AppEntry> = emptyList()
    private lateinit var adapter: AppGridAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        setContentView(R.layout.dialog_app_drawer)

        val rv = findViewById<RecyclerView>(R.id.rvApps)
        val etSearch = findViewById<EditText>(R.id.etSearchApps)
        findViewById<View>(R.id.btnCloseDrawer).setOnClickListener { dismiss() }

        allApps = loadApps()
        adapter = AppGridAdapter(
            items = allApps,
            onClick = {
                if (PackageResolver.launchPackage(context, it.packageName)) {
                    dismiss()
                } else {
                    Toast.makeText(context, "Unable to launch ${it.label}", Toast.LENGTH_SHORT).show()
                }
            },
            onLongClick = { showAssignDialog(it) }
        )
        rv.layoutManager = GridLayoutManager(context, 6)
        rv.adapter = adapter

        etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val locale = Locale.getDefault()
                val q = s?.toString()?.trim()?.lowercase(locale).orEmpty()
                adapter.update(if (q.isEmpty()) allApps else allApps.filter { it.label.lowercase(locale).contains(q) })
            }
            override fun afterTextChanged(s: Editable?) {}
        })
    }

    private fun loadApps(): List<AppEntry> {
        val pm = context.packageManager
        val locale = Locale.getDefault()
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(intent, 0)
            .filter { it.activityInfo.packageName != context.packageName }
            .map { AppEntry(it.loadLabel(pm).toString(), it.activityInfo.packageName, it.loadIcon(pm)) }
            .sortedBy { it.label.lowercase(locale) }
    }

    private fun showAssignDialog(app: AppEntry) {
        val hostActivity = ownerActivity ?: (context as? Activity)
        if (hostActivity != null && (hostActivity.isFinishing || hostActivity.isDestroyed)) return
        val labels = arrayOf("Bind to Phone", "Bind to Maps", "Bind to Radio", "Bind to Music")
        val keys = arrayOf(LauncherPrefs.SLOT_CALL, LauncherPrefs.SLOT_NAV, LauncherPrefs.SLOT_RADIO, LauncherPrefs.SLOT_MUSIC)
        AlertDialog.Builder(context)
            .setTitle(app.label)
            .setItems(labels) { _, which ->
                prefs.setSlotPackage(keys[which], app.packageName)
                Toast.makeText(context, "${app.label} linked", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private class AppGridAdapter(
        private var items: List<AppEntry>,
        private val onClick: (AppEntry) -> Unit,
        private val onLongClick: (AppEntry) -> Unit
    ) : RecyclerView.Adapter<AppGridAdapter.VH>() {
        class VH(v: View) : RecyclerView.ViewHolder(v) {
            val icon: ImageView = v.findViewById(R.id.ivAppIcon)
            val label: TextView = v.findViewById(R.id.tvAppLabel)
        }
        fun update(list: List<AppEntry>) { items = list; notifyDataSetChanged() }
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            VH(LayoutInflater.from(parent.context).inflate(R.layout.item_app_grid, parent, false))
        override fun getItemCount() = items.size
        override fun onBindViewHolder(h: VH, pos: Int) {
            val app = items[pos]
            h.icon.setImageDrawable(app.icon)
            h.label.text = app.label
            h.itemView.setOnClickListener { onClick(app) }
            h.itemView.setOnLongClickListener { onLongClick(app); true }
        }
    }
}
