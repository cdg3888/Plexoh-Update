package com.cdgapp.plexoh

import android.app.PictureInPictureParams
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.Rational
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.cdgapp.plexoh.ui.navigation.PlexohApp
import com.cdgapp.plexoh.ui.state.PlexohActivityCoordinator
import com.cdgapp.plexoh.ui.theme.PlexohTheme
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

@AndroidEntryPoint
class MainActivity : FragmentActivity() {

    @Inject
    lateinit var activityCoordinator: PlexohActivityCoordinator

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleNavigationIntent(intent)

        lifecycleScope.launch {
            activityCoordinator.pipEnterRequestCounter.drop(1).collect {
                enterPlexohPipMode()
            }
        }

        setContent {
            PlexohTheme {
                PlexohApp()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleNavigationIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        activityCoordinator.onAppForegrounded()
    }

    override fun onStop() {
        super.onStop()
        val inPip = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && isInPictureInPictureMode
        if (!isChangingConfigurations && !inPip) {
            activityCoordinator.onAppBackgrounded()
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (activityCoordinator.canEnterPipOnLeave.value) {
            enterPlexohPipMode()
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        activityCoordinator.setInPipMode(isInPictureInPictureMode)
    }

    private fun enterPlexohPipMode() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching {
                val (w, h) = activityCoordinator.pipAspectRatio.value
                val params = PictureInPictureParams.Builder()
                    .setAspectRatio(Rational(w.coerceAtLeast(1), h.coerceAtLeast(1)))
                    .build()
                enterPictureInPictureMode(params)
            }
        }
    }

    private fun handleNavigationIntent(intent: Intent?) {
        val targetRoute = intent?.getStringExtra(EXTRA_TARGET_ROUTE) ?: return
        if (targetRoute.isNotBlank()) {
            activityCoordinator.requestNavigateToRoute(targetRoute)
            intent.removeExtra(EXTRA_TARGET_ROUTE)
        }
    }

    companion object {
        const val EXTRA_TARGET_ROUTE = "plexoh_target_route"
    }
}
