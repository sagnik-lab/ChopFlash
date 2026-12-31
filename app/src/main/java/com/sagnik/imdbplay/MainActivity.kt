package com.sagnik.imdbplay

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import android.text.InputType

class MainActivity : Activity() {
    private enum class MediaType { MOVIE, TV }

    private var mediaType = MediaType.MOVIE
    private lateinit var movieButton: Button
    private lateinit var tvButton: Button
    private lateinit var idInput: EditText
    private lateinit var seasonInput: EditText
    private lateinit var episodeInput: EditText
    private lateinit var tvOptions: LinearLayout
    private lateinit var player: WebView
    private lateinit var emptyHint: TextView

    private val bg = Color.BLACK
    private val white = Color.WHITE
    private val muted = Color.rgb(155, 155, 155)
    private val accent = Color.rgb(55, 110, 220)

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(bg)
            setPadding(dp(16), dp(14), dp(16), dp(10))
        }

        val typeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        movieButton = makeButton("MOVIE")
        tvButton = makeButton("TV")
        typeRow.addView(movieButton, LinearLayout.LayoutParams(0, dp(46), 1f).apply { marginEnd = dp(6) })
        typeRow.addView(tvButton, LinearLayout.LayoutParams(0, dp(46), 1f).apply { marginStart = dp(6) })
        page.addView(typeRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46)))

        val inputRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        idInput = EditText(this).apply {
            hint = "TMDB ID"
            setHintTextColor(muted)
            setTextColor(white)
            textSize = 16f
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_NUMBER
            setPadding(dp(12), 0, dp(12), 0)
            setBackgroundColor(Color.rgb(28, 28, 28))
        }
        val playButton = makeButton("PLAY").apply { setOnClickListener { loadSelectedTitle() } }
        inputRow.addView(idInput, LinearLayout.LayoutParams(0, dp(52), 1f).apply { marginEnd = dp(8) })
        inputRow.addView(playButton, LinearLayout.LayoutParams(dp(88), dp(52)))
        page.addView(inputRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)).apply {
            topMargin = dp(12)
        })

        tvOptions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
        }
        seasonInput = makeNumberInput("Season", "1")
        episodeInput = makeNumberInput("Episode", "1")
        tvOptions.addView(seasonInput, LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(6) })
        tvOptions.addView(episodeInput, LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginStart = dp(6) })
        page.addView(tvOptions, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)).apply {
            topMargin = dp(10)
        })

        val playerFrame = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
        }
        player = WebView(this).apply {
            setBackgroundColor(Color.BLACK)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.loadsImagesAutomatically = true
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            settings.javaScriptCanOpenWindowsAutomatically = false
            settings.setSupportMultipleWindows(false)
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            webChromeClient = WebChromeClient()
            webViewClient = WebViewClient()
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
        }
        emptyHint = TextView(this).apply {
            text = "PLAYER"
            textSize = 12f
            setTextColor(Color.rgb(65, 65, 65))
            gravity = Gravity.CENTER
        }
        playerFrame.addView(player, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        playerFrame.addView(emptyHint, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(1)
        ))
        page.addView(playerFrame, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ).apply { topMargin = dp(12) })

        setContentView(page)
        movieButton.setOnClickListener { setMediaType(MediaType.MOVIE) }
        tvButton.setOnClickListener { setMediaType(MediaType.TV) }
        setMediaType(MediaType.MOVIE)
    }

    private fun loadSelectedTitle() {
        val id = idInput.text.toString().trim()
        if (id.isEmpty() || id.toLongOrNull() == null || id.toLong() <= 0L) {
            Toast.makeText(this, "Enter a valid TMDB ID", Toast.LENGTH_SHORT).show()
            return
        }

        val url = if (mediaType == MediaType.MOVIE) {
            "https://vidbolt.xyz/movie/$id"
        } else {
            val season = seasonInput.text.toString().trim().toIntOrNull()
            val episode = episodeInput.text.toString().trim().toIntOrNull()
            if (season == null || episode == null || season < 0 || episode < 1) {
                Toast.makeText(this, "Enter a valid season and episode", Toast.LENGTH_SHORT).show()
                return
            }
            "https://vidbolt.xyz/tv/$id/$season/$episode"
        }

        emptyHint.visibility = View.GONE
        val html = """
            <!doctype html>
            <html><head>
            <meta name="viewport" content="width=device-width, initial-scale=1, maximum-scale=1">
            <style>
              html,body { margin:0; padding:0; width:100%; height:100%; background:#000; overflow:hidden; }
              iframe { display:block; border:0; width:100%; height:100%; background:#000; }
            </style>
            </head><body>
            <iframe src="$url" width="100%" height="100%" frameborder="0"
              allowfullscreen
              allow="autoplay; encrypted-media; picture-in-picture; fullscreen"></iframe>
            </body></html>
        """.trimIndent()

        player.loadDataWithBaseURL("https://vidbolt.xyz/", html, "text/html", "UTF-8", null)
    }

    private fun setMediaType(type: MediaType) {
        mediaType = type
        val tvMode = type == MediaType.TV
        tvOptions.visibility = if (tvMode) View.VISIBLE else View.GONE
        styleModeButton(movieButton, !tvMode)
        styleModeButton(tvButton, tvMode)
    }

    private fun styleModeButton(button: Button, selected: Boolean) {
        button.setBackgroundColor(if (selected) accent else Color.rgb(35, 35, 35))
        button.setTextColor(white)
    }

    private fun makeButton(label: String) = Button(this).apply {
        text = label
        textSize = 13f
        isAllCaps = false
        setTextColor(white)
        setBackgroundColor(Color.rgb(35, 35, 35))
        minHeight = 0
        minimumHeight = 0
        stateListAnimator = null
    }

    private fun makeNumberInput(label: String, initial: String) = EditText(this).apply {
        hint = label
        setHintTextColor(muted)
        setTextColor(white)
        setText(initial)
        textSize = 14f
        setSingleLine(true)
        inputType = InputType.TYPE_CLASS_NUMBER
        setPadding(dp(12), 0, dp(12), 0)
        setBackgroundColor(Color.rgb(28, 28, 28))
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()

    override fun onDestroy() {
        if (::player.isInitialized) {
            player.stopLoading()
            player.loadUrl("about:blank")
            player.destroy()
        }
        super.onDestroy()
    }
}
