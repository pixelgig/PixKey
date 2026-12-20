package com.pixelgig.pixkey

import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.GridView
import me.rerere.hugeicons.stroke.Key01
import me.rerere.hugeicons.stroke.Message01
import me.rerere.hugeicons.stroke.Refresh
import me.rerere.hugeicons.stroke.SlidersHorizontal

class MainActivity : FragmentActivity() {
    private lateinit var controller: PixController

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        controller = PixController(this, AppPrefs(this))
        if (intent.getBooleanExtra("pixkey_open_vault", false)) controller.requestedTab = "Vault"
        setContent {
            controller.uiTick
            controller.onboardingDone
            controller.unlocked
            val prefsRevision by controller.prefs.changes.collectAsStateWithLifecycle()
            val settings by controller.settingsStore.settingsFlow.collectAsStateWithLifecycle()
            LaunchedEffect(settings) { controller.nativeSettings = settings }
            PixKeyTheme(controller.prefs) {
                if (prefsRevision < 0) return@PixKeyTheme
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Box(Modifier.fillMaxSize()) {
                        when {
                            !controller.onboardingDone -> OnboardingScreen(controller)
                            !controller.unlocked -> LockScreen(controller)
                            else -> MainShell(controller)
                        }
                        MessageDialog(controller)
                        PinPromptDialog(controller)
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        controller.applySecureFlag()
        controller.onForegrounded()
    }

    override fun onStop() {
        super.onStop()
        controller.onBackgrounded()
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        controller.touch()
    }
}

@Composable
private fun PixLogo(size: Int = 64) {
    Image(painterResource(com.pixelgig.pixkey.R.drawable.keymark), contentDescription = "PixKey logo", modifier = Modifier.size(size.dp))
}

@Composable
fun OnboardingScreen(controller: PixController) {
    var showPinSetup by rememberSaveable { mutableStateOf(false) }
    var pin1 by rememberSaveable { mutableStateOf("") }
    var pin2 by rememberSaveable { mutableStateOf("") }
    var pinError by remember { mutableStateOf("") }
    Column(
        modifier = Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(16.dp))
        PixLogo(96)
        Text("PixKey", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
        Text("by PixelGig", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        Text(
            "One private vault for your API keys, quotas, models and Playground. Chat, discovery and exports share one credential record.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        PixCard {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Protect the app?", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    "App lock asks for your biometric or device PIN before the vault opens. You can decline now and turn it on later in Settings.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(
                    onClick = { controller.requestEnableLockOnboarding() },
                    enabled = !controller.busy,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Turn on app lock") }
                OutlinedButton(
                    onClick = { showPinSetup = !showPinSetup },
                    enabled = !controller.busy,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (showPinSetup) "Hide app PIN setup" else "Use a custom app PIN") }
                if (showPinSetup) {
                    OutlinedTextField(pin1, { pin1 = it.filter(Char::isDigit).take(8) }, label = { Text("New app PIN (4-8 digits)") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(pin2, { pin2 = it.filter(Char::isDigit).take(8) }, label = { Text("Confirm app PIN") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), modifier = Modifier.fillMaxWidth())
                    if (pinError.isNotBlank()) Text(pinError, color = MaterialTheme.colorScheme.error)
                    Button(
                        onClick = {
                            pinError = when {
                                pin1.length < 4 -> "PIN must have at least 4 digits."
                                pin1 != pin2 -> "PIN entries do not match."
                                else -> ""
                            }
                            if (pinError.isEmpty()) controller.requestEnableLockOnboarding(pin1)
                        },
                        enabled = !controller.busy,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Enable PIN lock") }
                }
                TextButton(onClick = { controller.completeOnboardingWithoutLock() }, enabled = !controller.busy, modifier = Modifier.fillMaxWidth()) {
                    Text("Not now · continue without app lock")
                }
                Text(
                    "Vault entries are encrypted with SQLCipher and an Android Keystore key. Disabling lock later rewraps the key safely. Plaintext exports always ask for confirmation and fresh authentication.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Text("PixKey ${APP_VERSION_NAME} · AGPL-3.0 · No analytics", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun LockScreen(controller: PixController) {
    val context = LocalContext.current
    var pin by remember { mutableStateOf("") }
    var resetConfirm by remember { mutableStateOf(false) }
    val pinMode = controller.prefs.authMode == "pin" && controller.prefs.pinHash.isNotBlank()
    BackHandler {
        (context as? FragmentActivity)?.moveTaskToBack(true)
    }
    if (!pinMode) {
        LaunchedEffect(controller.unlocked, controller.busy) {
            if (!controller.unlocked && !controller.busy) controller.unlockRequested()
        }
    }
    Column(
        modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(28.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        PixLogo(104)
        Spacer(Modifier.height(18.dp))
        Text("PixKey", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
        Text("by PixelGig · Private API vault", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(26.dp))
        if (controller.keyLost) {
            Text(
                "The encrypted vault is intact, but its key cannot be unlocked on this device. Restore a backup, or reset the vault to start again.",
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(12.dp))
            Button(onClick = { resetConfirm = true }, enabled = !controller.busy, modifier = Modifier.fillMaxWidth()) { Text("Reset vault (erases local entries)") }
        } else if (pinMode) {
            OutlinedTextField(
                value = pin,
                onValueChange = { pin = it.filter(Char::isDigit).take(8); controller.pinPromptError = "" },
                label = { Text("App PIN") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                modifier = Modifier.fillMaxWidth(),
            )
            if (controller.pinPromptError.isNotBlank()) {
                Text(controller.pinPromptError, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 6.dp))
            }
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = {
                    controller.verifyPin(pin) {
                        pin = ""
                        controller.openVaultDirect()
                    }
                },
                enabled = !controller.busy && pin.isNotEmpty(),
                modifier = Modifier.fillMaxWidth(),
            ) { Text(if (controller.busy) "Unlocking…" else "Unlock vault") }
        } else {
            Button(onClick = { controller.unlockRequested() }, enabled = !controller.busy, modifier = Modifier.fillMaxWidth()) {
                Text(if (controller.busy) "Unlocking…" else "Unlock vault")
            }
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = { controller.unlockRequested() }, enabled = !controller.busy) { Text("Use biometric or device screen lock") }
        }
        if (controller.busy) {
            Spacer(Modifier.height(16.dp))
            CircularProgressIndicator()
        }
        Spacer(Modifier.height(18.dp))
        Text("Protected by Android device authentication and Keystore wrapping", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
    if (resetConfirm) {
        var confirmation by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { resetConfirm = false },
            title = { Text("Reset the local vault?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("This erases the local encrypted vault and its wrapper. Backups and native chat data are not deleted. Type ERASE to confirm.")
                    OutlinedTextField(confirmation, { confirmation = it }, label = { Text("Type ERASE") }, singleLine = true)
                }
            },
            confirmButton = {
                TextButton(onClick = { resetConfirm = false; controller.resetVault() }, enabled = confirmation == "ERASE") { Text("Reset vault") }
            },
            dismissButton = { TextButton(onClick = { resetConfirm = false }) { Text("Cancel") } },
        )
    }
}

@Composable
fun MessageDialog(controller: PixController) {
    if (controller.message.isNotBlank()) {
        AlertDialog(
            onDismissRequest = { controller.dismissMessage() },
            title = { Text("PixKey") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(controller.message)
                }
            },
            confirmButton = { TextButton(onClick = { controller.dismissMessage() }) { Text("OK") } },
        )
    }
}

@Composable
fun PinPromptDialog(controller: PixController) {
    val title = controller.pinPromptTitle ?: return
    var pin by remember(title) { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { controller.dismissPinPrompt() },
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Enter your app PIN to continue.")
                OutlinedTextField(
                    value = pin,
                    onValueChange = { pin = it.filter(Char::isDigit).take(8); controller.pinPromptError = "" },
                    label = { Text("App PIN") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                )
                if (controller.pinPromptError.isNotBlank()) Text(controller.pinPromptError, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(onClick = { controller.submitPinPrompt(pin) }, enabled = pin.isNotEmpty()) { Text("Confirm") }
        },
        dismissButton = { TextButton(onClick = { controller.dismissPinPrompt() }) { Text("Cancel") } },
    )
}

@Composable
fun MainShell(controller: PixController) {
    var tab by rememberSaveable { mutableStateOf("Dashboard") }
    var previousTab by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(controller.requestedTab) {
        controller.requestedTab?.let {
            if (it in listOf("Dashboard", "Vault", "Playground", "Settings") && it != tab) {
                previousTab = tab
                tab = it
            }
            controller.requestedTab = null
        }
    }
    val prefs = controller.prefs
    val tabs = listOf(
        Triple("Dashboard", HugeIcons.GridView, "Dashboard"),
        Triple("Vault", HugeIcons.Key01, "Vault"),
        Triple("Playground", HugeIcons.Message01, "Playground"),
        Triple("Settings", HugeIcons.SlidersHorizontal, "Settings"),
    )
    BackHandler(enabled = tab != "Dashboard") {
        val backTarget = previousTab?.takeIf { it != tab }
        if (backTarget != null) {
            tab = backTarget
            previousTab = null
        } else {
            tab = "Dashboard"
        }
    }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            // Hide the shell top bar on the Playground tab so the polished ChatPage top bar
            // isn't doubled up; PixKey's bottom bar stays visible.
            if (tab != "Playground") {
                Surface(color = MaterialTheme.colorScheme.background) {
                    Row(
                        modifier = Modifier.fillMaxWidth().safeDrawingPadding().padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PixLogo(28)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            "PixKey",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f),
                        )
                        if (controller.offline) {
                            Badge("Offline", WarnAmber)
                            Spacer(Modifier.width(8.dp))
                        }
                        if (controller.refreshing) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        } else {
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier.size(36.dp),
                            ) {
                                IconButton(onClick = { controller.refreshAll() }) {
                                    Icon(
                                        imageVector = HugeIcons.Refresh,
                                        contentDescription = "Refresh providers",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                        if (controller.prefs.lockEnabled) {
                            Spacer(Modifier.width(8.dp))
                            TextButton(onClick = { controller.lock() }) { Text("Lock") }
                        }
                    }
                }
            }
        },
        bottomBar = {
            NavigationBar(
                containerColor = MaterialTheme.colorScheme.surface,
                tonalElevation = 0.dp,
            ) {
                tabs.forEach { (name, iconVec, desc) ->
                    val isSelected = tab == name
                    NavigationBarItem(
                        selected = isSelected,
                        onClick = { tab = name },
                        icon = {
                            Icon(
                                imageVector = iconVec,
                                contentDescription = desc,
                                modifier = Modifier.size(22.dp),
                            )
                        },
                        label = {
                            if (prefs.navLabels) {
                                Text(name, style = MaterialTheme.typography.labelSmall, fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal)
                            }
                        },
                        alwaysShowLabel = prefs.navLabels,
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = MaterialTheme.colorScheme.primary,
                            selectedTextColor = MaterialTheme.colorScheme.primary,
                            indicatorColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                            unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        ),
                    )
                }
            }
        },
    ) { padding ->
        val contentPadding = if (tab == "Playground") {
            PaddingValues(bottom = padding.calculateBottomPadding())
        } else {
            padding
        }
        Box(Modifier.padding(contentPadding).fillMaxSize()) {
            val page: @Composable (String) -> Unit = { current ->
                when (current) {
                    "Dashboard" -> DashboardScreen(controller)
                    "Vault" -> VaultScreen(controller)
                    "Playground" -> PlaygroundScreen(controller)
                    else -> SettingsScreen(controller)
                }
            }
            if (prefs.animations) {
                Crossfade(targetState = tab, label = "pixkey_tab") { current -> page(current) }
            } else {
                page(tab)
            }
        }
    }
}
