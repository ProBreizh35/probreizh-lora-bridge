package fr.probreizh.lorabridge

import android.app.Activity
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 64, 36, 36)
        }
        root.addView(TextView(this).apply {
            text = "ProBreizh LoRa Bridge"
            textSize = 25f
        })
        root.addView(TextView(this).apply {
            text = "Socle Android V0.1 — liaison MeshCore BLE et synchronisation non encore disponibles. Aucune mesure n'est collectée."
            textSize = 16f
        })
        setContentView(root)
    }
}
