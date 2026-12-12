package com.mytv.iptvplayer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mytv.iptvplayer.ui.theme.AccentBlue
import com.mytv.iptvplayer.ui.theme.AccentSky
import com.mytv.iptvplayer.ui.theme.BgMain
import com.mytv.iptvplayer.ui.theme.BgPanel
import com.mytv.iptvplayer.ui.theme.BorderColor
import com.mytv.iptvplayer.ui.theme.GreenLight
import com.mytv.iptvplayer.ui.theme.RedErr
import com.mytv.iptvplayer.ui.theme.TextMain
import com.mytv.iptvplayer.ui.theme.TextMuted

@Composable
fun LoginScreen(
    state: PlayerUiState,
    onFeedUrlChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onRememberChange: (Boolean) -> Unit,
    onLoginClick: () -> Unit,
) {
    var passwordVisible by remember { mutableStateOf(false) }
    var showAdvanced by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    colors = listOf(Color(0xFF1D263B), BgMain, Color(0xFF06080D))
                )
            )
            .statusBarsPadding()
            .imePadding()
            .padding(20.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .clip(RoundedCornerShape(18.dp))
                .background(BgPanel.copy(alpha = 0.94f))
                .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(18.dp))
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("📺", fontSize = 28.sp)
                Column {
                    Text(
                        text = "IPTV 极速直连工作台",
                        color = TextMain,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "内置 Hysteria2 优选代理 · 原画直连播",
                        color = GreenLight,
                        fontSize = 12.sp,
                    )
                }
            }

            Text(
                text = "已内置 ${state.proxyNodes.size} 个加速代理节点，解锁后将自动测速选出延迟最低的线路并拉取最新精选频道。",
                color = TextMuted,
                fontSize = 12.sp,
                lineHeight = 17.sp,
            )

            OutlinedTextField(
                value = state.password,
                onValueChange = onPasswordChange,
                label = { Text("访问密码", fontSize = 12.sp) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                leadingIcon = {
                    Icon(Icons.Default.Lock, contentDescription = null, tint = TextMuted)
                },
                trailingIcon = {
                    IconButton(onClick = { passwordVisible = !passwordVisible }) {
                        Icon(
                            imageVector = if (passwordVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                            contentDescription = "显示/隐藏密码",
                            tint = TextMuted,
                        )
                    }
                },
                visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { onLoginClick() }),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = AccentBlue,
                    unfocusedBorderColor = BorderColor,
                    focusedTextColor = TextMain,
                    unfocusedTextColor = TextMain,
                    focusedLabelColor = AccentSky,
                    unfocusedLabelColor = TextMuted,
                    cursorColor = AccentSky,
                ),
            )

            Text(
                text = if (showAdvanced) "▲ 收起高级配置（4H云端巡检地址）" else "▼ 高级配置（自定义 4H 云端巡检 JSON 地址）",
                color = AccentSky,
                fontSize = 12.sp,
                modifier = Modifier.clickable { showAdvanced = !showAdvanced },
            )

            if (showAdvanced) {
                OutlinedTextField(
                    value = state.feedUrl,
                    onValueChange = onFeedUrlChange,
                    label = { Text("巡检清单 Raw JSON 地址 (可选)", fontSize = 11.sp) },
                    placeholder = { Text("留空则使用 App 内置精选清单", fontSize = 11.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = AccentBlue,
                        unfocusedBorderColor = BorderColor,
                        focusedTextColor = TextMain,
                        unfocusedTextColor = TextMain,
                        focusedLabelColor = AccentSky,
                        unfocusedLabelColor = TextMuted,
                        cursorColor = AccentSky,
                    ),
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onRememberChange(!state.rememberLogin) },
            ) {
                Checkbox(
                    checked = state.rememberLogin,
                    onCheckedChange = onRememberChange,
                    colors = CheckboxDefaults.colors(
                        checkedColor = AccentBlue,
                        uncheckedColor = TextMuted,
                        checkmarkColor = Color.White,
                    ),
                )
                Text(
                    text = "记住解锁状态（下次启动自动优选节点直接看台）",
                    color = TextMuted,
                    fontSize = 12.sp,
                )
            }

            if (!state.loginError.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(RedErr.copy(alpha = 0.16f))
                        .border(1.dp, RedErr.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                ) {
                    Text(
                        text = state.loginError,
                        color = Color(0xFFFCA5A5),
                        fontSize = 12.sp,
                    )
                }
            }

            Button(
                onClick = onLoginClick,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp),
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = AccentBlue,
                    contentColor = Color.White,
                ),
            ) {
                Text("自动优选线路并进入", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
