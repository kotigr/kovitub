package com.kovitub.app

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("kovitub", Context.MODE_PRIVATE) }
    private var registered = false

    private val statusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            render()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        if (prefs.getBoolean("dark_mode", isSystemDark())) {
            setTheme(android.R.style.Theme_Material_NoActionBar)
        } else {
            setTheme(android.R.style.Theme_Material_Light_NoActionBar)
        }
        super.onCreate(savedInstanceState)
        render()
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter(VpnTunnelService.ACTION_STATUS)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(statusReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(statusReceiver, filter)
        }
        registered = true
        render()
    }

    override fun onStop() {
        if (registered) {
            unregisterReceiver(statusReceiver)
            registered = false
        }
        super.onStop()
    }

    private fun isSystemDark(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    private fun render() {
        val dark = prefs.getBoolean("dark_mode", isSystemDark())
        val connected = prefs.getBoolean("vpn_connected", false)
        val bg = if (dark) Color.rgb(17, 19, 29) else Color.rgb(241, 243, 250)
        val card = if (dark) Color.rgb(35, 38, 53) else Color.WHITE
        val primary = if (dark) Color.WHITE else Color.rgb(27, 29, 43)
        val secondary = if (dark) Color.rgb(172, 176, 195) else Color.rgb(112, 117, 137)
        val accent = Color.rgb(105, 92, 255)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(28), dp(24), dp(24))
            setBackgroundColor(bg)
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val brand = TextView(this).apply {
            text = "kovi\u2022tub"
            textSize = 25f
            setTextColor(primary)
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
        }
        val themeButton = TextView(this).apply {
            text = if (dark) "☀" else "☾"
            textSize = 22f
            gravity = Gravity.CENTER
            setTextColor(primary)
            background = rounded(card, 18)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            setOnClickListener {
                prefs.edit().putBoolean("dark_mode", !dark).apply()
                recreate()
            }
        }
        header.addView(brand)
        header.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        header.addView(themeButton)
        root.addView(header, matchWrap())

        val intro = TextView(this).apply {
            text = "YouTube без лишних ограничений"
            textSize = 14f
            setTextColor(secondary)
            gravity = Gravity.CENTER
        }
        root.addView(intro, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(42)
            bottomMargin = dp(24)
        })

        val statusCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = rounded(card, 28)
            setPadding(dp(22), dp(30), dp(22), dp(30))
        }
        val orb = TextView(this).apply {
            text = "▶"
            textSize = 34f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(125, 92, 255), Color.rgb(70, 116, 255))
            ).apply { shape = GradientDrawable.OVAL }
            layoutParams = LinearLayout.LayoutParams(dp(88), dp(88))
        }
        val status = TextView(this).apply {
            text = if (connected) "YouTube подключён" else "YouTube отключён"
            textSize = 21f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(primary)
            gravity = Gravity.CENTER
        }
        val detail = TextView(this).apply {
            text = if (connected)
                "VPN-маршрут включён только для официального приложения YouTube."
            else
                "Подключение затронет только официальное приложение YouTube. Остальные приложения останутся без изменений."
            textSize = 14f
            setTextColor(secondary)
            gravity = Gravity.CENTER
            setLineSpacing(dp(3).toFloat(), 1f)
        }
        val toggle = Button(this).apply {
            text = if (connected) "Отключить" else "Подключить YouTube"
            textSize = 15f
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = rounded(accent, 18)
            setPadding(dp(20), dp(12), dp(20), dp(12))
            setOnClickListener {
                if (prefs.getBoolean("vpn_connected", false)) {
                    val stop = Intent(this@MainActivity, VpnTunnelService::class.java)
                        .setAction(VpnTunnelService.ACTION_STOP)
                    startService(stop)
                } else {
                    val prepare = VpnService.prepare(this@MainActivity)
                    if (prepare != null) {
                        @Suppress("DEPRECATION")
                        startActivityForResult(prepare, VPN_REQUEST)
                    } else {
                        startVpn()
                    }
                }
            }
        }

        statusCard.addView(orb)
        statusCard.addView(status, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(22) })
        statusCard.addView(detail, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        statusCard.addView(toggle, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(22) })
        root.addView(statusCard, LinearLayout.LayoutParams(-1, -2))

        val info = TextView(this).apply {
            text = "ТОЛЬКО YOUTUBE\n\nkovitub использует локальный VPN на телефоне. Интернет остальных приложений не перенаправляется через kovitub."
            textSize = 13f
            setTextColor(secondary)
            background = rounded(card, 22)
            setPadding(dp(18), dp(18), dp(18), dp(18))
            setLineSpacing(dp(4).toFloat(), 1f)
        }
        root.addView(info, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) })

        val footer = TextView(this).apply {
            text = "kovitub  •  версия 0.2.0"
            textSize = 12f
            setTextColor(secondary)
            gravity = Gravity.CENTER
        }
        root.addView(footer, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(24) })

        setContentView(root)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        if (!dark) {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility =
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = 0
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == VPN_REQUEST && resultCode == RESULT_OK) startVpn()
    }

    private fun startVpn() {
        val intent = Intent(this, VpnTunnelService::class.java).setAction(VpnTunnelService.ACTION_START)
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
    }

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
    private fun matchWrap() = LinearLayout.LayoutParams(-1, -2)

    companion object {
        private const val VPN_REQUEST = 701
    }
}
