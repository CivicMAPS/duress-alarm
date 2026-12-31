package com.civicmaps.duress

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.civicmaps.duress.ui.AppHeader
import com.civicmaps.duress.ui.DuressTheme
import com.civicmaps.duress.ui.Screen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { DuressTheme { Screen { AppHeader("Duress Alarm") } } }
    }
}
