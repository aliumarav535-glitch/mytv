package com.mytv.iptvplayer

import android.content.pm.ActivityInfo
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mytv.iptvplayer.ui.LoginScreen
import com.mytv.iptvplayer.ui.PlayerScreen
import com.mytv.iptvplayer.ui.PlayerViewModel
import com.mytv.iptvplayer.ui.theme.BgMain
import com.mytv.iptvplayer.ui.theme.IPTVPlayerTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            val vm: PlayerViewModel = viewModel()
            val state by vm.uiState.collectAsStateWithLifecycle()

            LaunchedEffect(state.isFullscreen) {
                applyFullscreenWindowState(state.isFullscreen)
            }

            IPTVPlayerTheme(darkTheme = true, dynamicColor = false) {
                Surface(modifier = Modifier.fillMaxSize(), color = BgMain) {
                    if (!state.isLoggedIn) {
                        LoginScreen(
                            state = state,
                            onFeedUrlChange = vm::updateFeedUrl,
                            onPasswordChange = vm::updatePassword,
                            onRememberChange = vm::updateRememberLogin,
                            onLoginClick = vm::login,
                        )
                    } else {
                        PlayerScreen(
                            state = state,
                            player = vm.player,
                            onSearchChange = vm::updateSearchQuery,
                            onToggleGroup = vm::toggleGroup,
                            onToggleAllGroups = vm::toggleAllGroups,
                            onRefreshChannels = vm::loadChannels,
                            onSelectChannel = { ch, closeDrawer -> vm.playChannel(ch, closeDrawer) },
                            onOpenDrawer = vm::openDrawer,
                            onCloseDrawer = vm::closeDrawer,
                            onToggleTabletSidebar = vm::toggleTabletSidebar,
                            onToggleFullscreen = vm::toggleFullscreen,
                            onExitFullscreen = vm::exitFullscreen,
                            onPrevChannel = { vm.switchRelative(-1) },
                            onNextChannel = { vm.switchRelative(1) },
                            onReconnect = vm::reloadCurrentChannel,
                            onCopyStream = vm::copyCurrentStreamUrl,
                            onOpenDiag = vm::openDiagDialog,
                            onRunDiag = vm::runDiagnostics,
                            onOpenSub = vm::openSubDialog,
                            onCopyM3uExport = vm::copyM3uExport,
                            onFeedUrlChange = vm::updateFeedUrl,
                            onOpenNodes = vm::openNodeDialog,
                            onSelectNode = vm::selectProxyNode,
                            onRetestNodes = { vm.retestAllProxyNodes(autoPickBest = true) },
                            onAddNodesInput = vm::addNodesFromInput,
                            onDeleteNode = vm::deleteProxyNode,
                            onResetNodes = vm::resetDefaultNodes,
                            onCloseDialogs = vm::closeDialogs,
                            onLogout = vm::logout,
                        )
                    }
                }
            }
        }
    }

    private fun applyFullscreenWindowState(fullscreen: Boolean) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (fullscreen) {
            controller.hide(WindowInsetsCompat.Type.systemBars())
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }
}
