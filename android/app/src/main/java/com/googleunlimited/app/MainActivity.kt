package com.googleunlimited.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import com.googleunlimited.app.ui.navigation.GooglePhotosAppRoot
import com.googleunlimited.app.ui.theme.BgChrome
import com.googleunlimited.app.ui.theme.GooglePhotosDarkTheme
import com.googleunlimited.app.ui.viewmodel.MainViewModel

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(BgChrome.toArgb()),
            navigationBarStyle = SystemBarStyle.dark(BgChrome.toArgb())
        )
        super.onCreate(savedInstanceState)

        setContent {
            GooglePhotosDarkTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = BgChrome
                ) {
                    GooglePhotosAppRoot(viewModel = viewModel)
                }
            }
        }
    }
}
