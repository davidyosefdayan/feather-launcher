package app.featherlauncher

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Send feedback: a message typed here goes to the developer, with the phone model, Android and
 * Feather versions and a summary of Feather's settings. It needs no email app, browser or account:
 * Feather posts it to a small server (feedback-worker in this repo), which files it as an issue
 * in a private GitHub repo. Nothing personal is sent: no names, contacts, apps or places.
 */
class FeedbackSettings(private val s: SettingsActivity) {

    fun build(p: Palette) {
        val content = s.content
        val field = EditText(s).apply {
            hint = "Describe a problem or share an idea"
            setText(s.feedbackDraft)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            gravity = Gravity.TOP or Gravity.START
            minLines = 5
            // The server takes up to this many characters and turns away a longer message.
            filters = arrayOf(InputFilter.LengthFilter(MAX_LENGTH))
            // Locked while sending, so nothing typed meanwhile is lost when the draft clears.
            isEnabled = !sending
            style(TextStyle.Body, p.text)
            setHintTextColor(p.textTertiary)
            Ui.cursor(this, p.text)
            background = Ui.rounded(s, p.surfaceHigh, Ui.RADIUS_M)
            setPadding(Ui.dp(s, Ui.SPACE_L), Ui.dp(s, Ui.SPACE_M), Ui.dp(s, Ui.SPACE_L), Ui.dp(s, Ui.SPACE_M))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(t: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(t: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(t: Editable?) { s.feedbackDraft = t?.toString().orEmpty() }
            })
        }
        content.addView(s.spacer())
        content.addView(field, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = Ui.dp(s, Ui.SPACE_L)
            marginEnd = Ui.dp(s, Ui.SPACE_L)
        })
        content.addView(s.spacer())
        content.addView(Components.group(s, p, listOf(
            Components.row(s, p, 0, "See what's sent", chevron = true, inset = Ui.SPACE_L) { detailsSheet(p) },
        )))
        content.addView(Components.footnote(s, p,
            "Your phone model, Android version, Feather version and Feather settings are sent with it. No names, contacts, apps or places."))

        lateinit var send: TextView
        send = Components.actionButton(s, p, if (sending) "Sending…" else "Send") {
            val message = field.text.toString().trim()
            when {
                sending -> Unit
                message.isEmpty() -> Toast.makeText(s, "Write your feedback first", Toast.LENGTH_SHORT).show()
                else -> {
                    sending = true
                    send.text = "Sending…"
                    field.isEnabled = false
                    s.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(field.windowToken, 0)
                    send(s, message) { result ->
                        sending = false
                        if (s.isDestroyed) return@send
                        when (result) {
                            Result.SENT -> {
                                Toast.makeText(s, "Thanks for your feedback", Toast.LENGTH_SHORT).show()
                                // A different draft (the sent one discarded and a new one started)
                                // stays. Left for another page while it was sending: stays there.
                                if (s.feedbackDraft.trim() == message) {
                                    s.feedbackDraft = ""
                                    if (s.feedbackOpen) s.open(SettingsActivity.Page.MAIN)
                                    return@send
                                }
                            }
                            Result.TOO_MANY -> Toast.makeText(s, "Too many messages. Try again later.", Toast.LENGTH_LONG).show()
                            Result.FAILED -> Toast.makeText(s, "Couldn't send. Make sure you're online and try again.", Toast.LENGTH_LONG).show()
                        }
                        // The page may have been drawn again while it was sending; this updates the one
                        // showing, back in the box to edit or send again.
                        if (s.feedbackOpen) {
                            s.feedbackFocus = true
                            s.build()
                        }
                    }
                }
            }
        }
        s.barAction(send)

        // Ready to type straight away, with T9 or the keyboard.
        if (s.feedbackFocus) {
            s.feedbackFocus = false
            field.requestFocus()
            field.setSelection(field.text.length)
            field.post { s.getSystemService(InputMethodManager::class.java).showSoftInput(field, InputMethodManager.SHOW_IMPLICIT) }
        }
    }

    /** Everything that goes with the message, exactly as it's sent. */
    private fun detailsSheet(p: Palette) {
        val text = TextView(s).apply {
            text = "Phone: ${phone()}\nAndroid: ${android()}\nFeather: ${feather(s)}\n\n${settings(s)}"
            style(TextStyle.Secondary, p.text)
            setPadding(Ui.dp(s, Ui.SPACE_XL), 0, Ui.dp(s, Ui.SPACE_XL), Ui.dp(s, Ui.SPACE_L))
            // Keypad phones scroll the sheet by moving focus onto the text.
            isFocusable = true
        }
        val notesHeight = s.resources.displayMetrics.heightPixels * 55 / 100
        val scroll = object : ScrollView(s) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(notesHeight, MeasureSpec.AT_MOST))
        }.apply {
            isVerticalScrollBarEnabled = false
            isVerticalFadingEdgeEnabled = true
            setFadingEdgeLength(Ui.dp(s, Ui.SPACE_XL))
            addView(text)
        }
        s.overlays.showSheet("What's sent", scroll, scrollable = scroll)
    }

    enum class Result { SENT, TOO_MANY, FAILED }

    companion object {
        private const val ENDPOINT = "https://feather-feedback.david-yosef-dayan.workers.dev"
        /** Same as MAX_MESSAGE in feedback-worker. */
        private const val MAX_LENGTH = 5000

        /** Whether a message is on its way; Send does nothing until it's done. */
        private var sending = false

        fun phone() = "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}"
        fun android() = "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
        fun feather(context: Context) =
            "${context.getString(R.string.app_name)} ${context.packageManager.getPackageInfo(context.packageName, 0).versionName}"

        /**
         * How Feather is set up, to help find a problem: on/off settings, choices and counts.
         * Never names, numbers, apps, places or anything typed in.
         */
        fun settings(context: Context): String {
            val prefs = Prefs(context)
            val config = context.resources.configuration
            fun onOff(on: Boolean) = if (on) "On" else "Off"
            val keypad = config.keyboard == Configuration.KEYBOARD_12KEY || config.keyboard == Configuration.KEYBOARD_QWERTY
            return listOf(
                "Screen" to "${config.screenWidthDp}×${config.screenHeightDp} dp, text size ${config.fontScale}",
                "Keypad" to (if (config.keyboard == Configuration.KEYBOARD_12KEY) "Number keys" else if (keypad) "Keyboard" else "None"),
                "Language" to config.locales[0].toLanguageTag(),
                "Default home app" to (if (Setup.isHome(context)) "Feather" else "Another app"),
                "Theme" to "${prefs.themeMode.label}, ${prefs.colorStyle.label}, accent ${if (prefs.accentColor == 0) "from wallpaper" else "chosen"}",
                "Icons" to "${prefs.iconShape.label}, ${prefs.iconLook.label}, labels ${onOff(prefs.showLabels).lowercase()}",
                "Home screen" to "${prefs.homeSize.label} grid, dock ${onOff(prefs.showDock).lowercase()}, ${prefs.widgets.size} widgets",
                "App list" to "${if (prefs.drawerCategories) "Categories" else "All apps"}, ${if (prefs.drawerGrid) "grid" else "list"}",
                "Swipe down" to (if (prefs.swipeDownSearch) "Smart Search" else "Notifications"),
                "Key shortcuts" to KeyShortcuts.get(context).list.size.toString(),
                "App limits" to "${AppLimits.get(context).limits.count { it.enabled }} on",
                "Notification filters" to "${NotificationFilters.get(context).filters.count { it.enabled }} on",
                "Notification dots" to onOff(prefs.notificationBadges),
                "Notification access" to onOff(NotificationService.isEnabled(context)),
                "Hidden apps" to "${prefs.hidden.size}, PIN ${onOff(prefs.hiddenPin != null).lowercase()}",
                "Location" to (if (prefs.chosenPlace != null) "Chosen city" else "Current location"),
                "Second calendar" to prefs.secondCalendar.label,
                "Daily times" to (if (prefs.dailyZmanim) "Zmanim" else "Sunrise and sunset"),
                "Weather wallpaper" to onOff(prefs.weatherWallpaper),
                "Photo Shuffle" to onOff(prefs.shuffleOn),
                "Beta updates" to onOff(Updates.get(context).betas),
            ).joinToString("\n") { (name, value) -> "$name: $value" }
        }

        /** Posts it in the background; [done] runs on the main thread. */
        fun send(context: Context, message: String, done: (Result) -> Unit) {
            val app = context.applicationContext
            val body = JSONObject()
                .put("message", message)
                .put("phone", phone())
                .put("android", android())
                .put("feather", feather(app))
                .put("settings", settings(app))
                .toString()
            Thread {
                val result = runCatching { post(body) }.getOrDefault(Result.FAILED)
                android.os.Handler(android.os.Looper.getMainLooper()).post { done(result) }
            }.start()
        }

        /**
         * Tries up to three times: internet filters on many phones (Livigent, NetSpark) often turn
         * away the first connection to a site and let the next one through.
         */
        private fun post(body: String): Result {
            repeat(3) { attempt ->
                try {
                    val connection = (URL(ENDPOINT).openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"
                        connectTimeout = 15_000
                        readTimeout = 20_000
                        doOutput = true
                        setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    }
                    connection.outputStream.use { it.write(body.toByteArray()) }
                    val code = connection.responseCode
                    // A filter's "blocked" page can come back as a success: only the server's own
                    // answer counts.
                    val answer = runCatching {
                        (if (code < 400) connection.inputStream else connection.errorStream)
                            ?.bufferedReader()?.use { JSONObject(it.readText()) }
                    }.getOrNull()
                    connection.disconnect()
                    when {
                        code in 200..299 && answer?.optBoolean("ok") == true -> return Result.SENT
                        code == 429 && answer != null -> return Result.TOO_MANY
                        // Only an empty message is turned away, and Send doesn't post one.
                        code == 400 && answer != null -> return Result.FAILED
                    }
                } catch (_: java.io.IOException) {
                }
                if (attempt < 2) Thread.sleep(800L * (attempt + 1))
            }
            return Result.FAILED
        }
    }
}
