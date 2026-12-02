package app.featherlauncher

import android.content.ClipData
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File

/**
 * Hands Feather's own installed APK to the app picked to send it (Bluetooth, Quick Share and
 * others), so a friend can install it without internet. Read only, and only by the app it's
 * shared with.
 */
class ApkProvider : ContentProvider() {
    override fun onCreate() = true

    private fun apk() = File(context!!.applicationInfo.sourceDir)

    override fun getType(uri: Uri) = ShareFeather.APK_TYPE

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor {
        val columns = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        return MatrixCursor(columns).apply {
            addRow(columns.map {
                when (it) {
                    OpenableColumns.DISPLAY_NAME -> ShareFeather.fileName(context!!)
                    OpenableColumns.SIZE -> apk().length()
                    else -> null
                }
            })
        }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
        ParcelFileDescriptor.open(apk(), ParcelFileDescriptor.MODE_READ_ONLY)

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
}

/** Share Feather: send the app itself, or a link to download it. */
class ShareFeather(private val s: SettingsActivity) {

    /** The page: a QR code for phones with internet, then the two ways to send it. */
    fun build(p: Palette) {
        val content = s.content
        content.addView(s.spacer())
        content.addView(qrCard(p))
        content.addView(s.spacer())
        content.addView(Components.group(s, p, listOf(
            Components.row(s, p, R.drawable.ic_share, "Send the app", subtitle = "Bluetooth, Quick Share and more · ${size()}",
                inset = Ui.SPACE_L) { sendApp(s) },
            Components.row(s, p, R.drawable.ic_message, "Send a link", subtitle = "For a phone with internet",
                inset = Ui.SPACE_L) { sendLink(s) },
        )))
        content.addView(s.heading(p, "On their phone"))
        content.addView(Components.footnote(s, p,
            "Open the file and tap Install. If the phone says it isn't allowed, tap Settings, turn on Allow from this source, go back and tap Install."))
    }

    /** The sheet: the same choices, without the page. */
    fun sheet(p: Palette) {
        val column = LinearLayout(s).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, Ui.dp(s, Ui.SPACE_M))
            addView(Components.row(s, p, R.drawable.ic_share, "Send the app", subtitle = "Bluetooth, Quick Share and more · ${size()}") {
                s.overlays.dismiss()
                sendApp(s)
            })
            addView(Components.row(s, p, R.drawable.ic_message, "Send a link", subtitle = "For a phone with internet") {
                s.overlays.dismiss()
                sendLink(s)
            })
            addView(Components.row(s, p, R.drawable.ic_screenshot, "Show QR code", subtitle = "Scan it to download Feather") {
                s.overlays.dismiss()
                s.overlays.showSheet("Scan to download", LinearLayout(s).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(0, 0, 0, Ui.dp(s, Ui.SPACE_XL))
                    addView(qrCard(p))
                })
            })
        }
        s.overlays.showSheet("Share Feather", column)
    }

    private fun qrCard(p: Palette) = LinearLayout(s).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        addView(ImageView(s).apply {
            setImageResource(R.drawable.qr_download)
            // Black on white in every theme, so any camera reads it.
            background = Ui.rounded(s, 0xFFFFFFFF.toInt(), Ui.RADIUS_M)
            val pad = Ui.dp(s, Ui.SPACE_L)
            setPadding(pad, pad, pad, pad)
        }, LinearLayout.LayoutParams(Ui.dp(s, 200), Ui.dp(s, 200)))
        addView(TextView(s).apply {
            text = "Scan with the phone's camera to download Feather"
            style(TextStyle.Secondary, p.textSecondary)
            gravity = Gravity.CENTER
            setPadding(Ui.dp(s, Ui.SPACE_XL), Ui.dp(s, Ui.SPACE_M), Ui.dp(s, Ui.SPACE_XL), 0)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    private fun size() = "${(File(s.applicationInfo.sourceDir).length() + 500_000) / 1_000_000} MB"

    companion object {
        const val APK_TYPE = "application/vnd.android.package-archive"
        const val LINK = "https://github.com/davidyosefdayan/feather-launcher/releases/latest"

        fun fileName(context: Context) = context.getString(R.string.app_name).substringBefore(" Launcher") + ".apk"

        fun sendApp(context: Context) {
            val uri = Uri.parse("content://${context.packageName}.apk/${Uri.encode(fileName(context))}")
            val send = Intent(Intent.ACTION_SEND).setType(APK_TYPE)
                .putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            send.clipData = ClipData.newRawUri("", uri)
            context.startActivity(Intent.createChooser(send, "Send Feather"))
        }

        fun sendLink(context: Context) {
            val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, "Feather, a simple home screen for Android: $LINK")
            context.startActivity(Intent.createChooser(send, "Send link"))
        }
    }
}
