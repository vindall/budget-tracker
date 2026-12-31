package id.personal.budget

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import id.personal.budget.ui.AppTheme
import id.personal.budget.ui.RecorderApp

/** The app's only window. Compose draws every screen inside it. */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        budgetApp.deleteExpiredNotifications()
        enableEdgeToEdge()
        setContent { AppTheme { RecorderApp() } }
    }
}
