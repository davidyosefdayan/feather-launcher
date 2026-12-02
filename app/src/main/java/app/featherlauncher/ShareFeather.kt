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

/** Share Feather: send the app itself to a friend's phone, or a link to download it. */
class ShareFeather(private val s: SettingsActivity) {
    private fun dp(value: Number) = Ui.dp(s, value)

    fun build(p: Palette) {
        val content = s.content
        val brand = Brand(p.dark)
        // The main action: Android's share list with the app itself (Bluetooth, Quick Share and others).
        s.barAction("Send app") { sendApp(s) }
        content.addView(s.spacer())
        content.addView(hero(brand), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = dp(Ui.SPACE_L)
            marginEnd = dp(Ui.SPACE_L)
        })
        content.addView(s.spacer())
        content.addView(Components.group(s, p, listOf(
            Components.row(s, p, R.drawable.ic_message, "Send a link", subtitle = "For a phone with internet",
                inset = Ui.SPACE_L) { sendLink(s) },
        )))
        content.addView(s.heading(p, "On their phone"))
        listOf(
            "Open ${fileName(s)}.",
            "If the phone says it isn't allowed, tap Settings and turn on Allow from this source. Then go back.",
            "Tap Install.",
        ).forEachIndexed { i, text -> content.addView(step(p, brand, i + 1, text)) }
        content.addView(s.spacer())
        content.addView(s.spacer())
        content.addView(Components.group(s, p, listOf(
            Components.toggleRow(s, p, 0, "Show in home screen menu", s.prefs.shareInMenu) { s.prefs.shareInMenu = it },
        )))
    }

    /** The logo, and a QR code a phone with internet can scan to download Feather. */
    private fun hero(brand: Brand) = LinearLayout(s).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        background = Ui.rounded(s, brand.soft, Ui.RADIUS_XL)
        setPadding(dp(Ui.SPACE_XL), dp(Ui.SPACE_XL), dp(Ui.SPACE_XL), dp(Ui.SPACE_XL))
        addView(FeatherLogoView(s, brand.dark, 34))
        addView(ImageView(s).apply {
            setImageResource(R.drawable.qr_download)
            // Black on white in every theme, so any camera reads it.
            background = Ui.rounded(s, 0xFFFFFFFF.toInt(), Ui.RADIUS_M)
            val pad = dp(Ui.SPACE_M)
            setPadding(pad, pad, pad, pad)
            contentDescription = "QR code for $SITE/download"
        }, LinearLayout.LayoutParams(dp(176), dp(176)).apply { topMargin = dp(Ui.SPACE_XL) })
        addView(TextView(s).apply {
            text = SITE
            style(TextStyle.Label, brand.accent)
            gravity = Gravity.CENTER
            setPadding(0, dp(Ui.SPACE_L), 0, 0)
        })
    }

    /** One numbered step of installing it on the other phone. */
    private fun step(p: Palette, brand: Brand, number: Int, text: String) = LinearLayout(s).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(dp(Ui.SPACE_XL), dp(Ui.SPACE_M), dp(Ui.SPACE_XL), 0)
        addView(TextView(s).apply {
            this.text = number.toString()
            style(TextStyle.Caption, brand.onAccent)
            gravity = Gravity.CENTER
            background = Ui.rounded(s, brand.accent, Ui.RADIUS_PILL)
        }, LinearLayout.LayoutParams(dp(22), dp(22)).apply { topMargin = dp(1) })
        addView(TextView(s).apply {
            this.text = text
            style(TextStyle.Body, p.text)
            setLineSpacing(0f, 1.15f)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(Ui.SPACE_M) })
    }

    companion object {
        const val APK_TYPE = "application/vnd.android.package-archive"
        const val SITE = "featherlauncher.com"

        fun fileName(context: Context) = context.getString(R.string.app_name).substringBefore(" Launcher") + ".apk"

        /** Android's share list with Feather's own APK: Bluetooth where the phone sends apps that way, Quick Share and others. */
        fun sendApp(context: Context) {
            val uri = Uri.parse("content://${context.packageName}.apk/${Uri.encode(fileName(context))}")
            val send = Intent(Intent.ACTION_SEND).setType(APK_TYPE)
                .putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            send.clipData = ClipData.newRawUri("", uri)
            context.startActivity(Intent.createChooser(send, "Send Feather"))
        }

        /** A message to send with the link, which the person can change before sending. */
        fun sendLink(context: Context) {
            val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, "Here's Feather Launcher, the home screen I use: https://$SITE")
            context.startActivity(Intent.createChooser(send, "Send link"))
        }
    }
}
