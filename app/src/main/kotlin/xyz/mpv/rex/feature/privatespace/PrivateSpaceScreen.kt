package xyz.mpv.rex.feature.privatespace

import android.content.Context
import android.content.ContextWrapper
import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import xyz.mpv.rex.R
import xyz.mpv.rex.presentation.MotionStyle
import xyz.mpv.rex.presentation.Screen
import xyz.mpv.rex.presentation.components.CollapsibleHeaderScreen
import xyz.mpv.rex.ui.browser.LocalNavigationBarHeight
import xyz.mpv.rex.ui.utils.LocalBackStack
import xyz.mpv.rex.ui.utils.navigateBack
import xyz.mpv.rex.utils.history.HistoryManager
import xyz.mpv.rex.utils.media.MediaFormatter
import xyz.mpv.rex.utils.media.MediaUtils
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Private Space: videos moved here are copied into app-private storage (outside MediaStore), the
 * originals are deleted from shared storage, and the whole list is guarded by a 4-digit PIN with
 * optional fingerprint / face unlock. Entry point: Settings → Privacy & Security → Private Space.
 *
 * The files are hidden, not encrypted — see [PrivateSpaceRepository].
 */
@Serializable
object PrivateSpaceScreen : Screen {
  override val motion: MotionStyle
    get() = MotionStyle.Default

  @Composable
  override fun Content() {
    val context = LocalContext.current
    val backstack = LocalBackStack.current
    val lock = remember { PrivateSpaceLock(context) }
    var pinConfigured by remember { mutableStateOf(lock.isPinSet()) }
    var unlocked by remember { mutableStateOf(false) }
    var settingUpRecovery by remember { mutableStateOf(false) }

    // Relock as soon as the app leaves the foreground.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
      val observer =
        LifecycleEventObserver { _, event ->
          if (event == Lifecycle.Event.ON_STOP) {
            unlocked = false
          }
        }
      lifecycleOwner.lifecycle.addObserver(observer)
      onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    when {
      !pinConfigured ->
        if (settingUpRecovery) {
          RecoverySetupScreen(
            lock = lock,
            allowSkip = true,
            onBack = {
              settingUpRecovery = false
              unlocked = true
            },
            onFinished = {
              settingUpRecovery = false
              unlocked = true
            },
          )
        } else {
          PinFlowScreen(
            title = stringResource(R.string.private_space_setup_title),
            initialStep = PinFlowStep.EnterNew,
            lock = lock,
            onBack = { backstack.navigateBack() },
            onFinished = {
              pinConfigured = true
              settingUpRecovery = true
            },
          )
        }

      !unlocked ->
        PrivateSpaceLockScreen(
          lock = lock,
          onUnlocked = { unlocked = true },
          onBack = { backstack.navigateBack() },
          onWiped = {
            pinConfigured = false
            unlocked = false
          },
        )

      else ->
        PrivateSpaceVaultScreen(
          lock = lock,
          onBack = { backstack.navigateBack() },
          onLockNow = { unlocked = false },
        )
    }
  }
}

// ---------------------------------------------------------------------------------------------
// PIN flow: first-time setup, verifying the current PIN and changing it
// ---------------------------------------------------------------------------------------------

internal enum class PinFlowStep {
  VerifyOld,
  EnterNew,
  ConfirmNew,
}

@Composable
internal fun PinFlowScreen(
  title: String,
  initialStep: PinFlowStep,
  lock: PrivateSpaceLock,
  onBack: () -> Unit,
  onFinished: () -> Unit,
  newPinCopy: Boolean = initialStep == PinFlowStep.VerifyOld,
  verifyOnly: Boolean = false,
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  var step by remember { mutableStateOf(initialStep) }
  var firstPin by remember { mutableStateOf("") }
  var input by remember { mutableStateOf("") }
  var error by remember { mutableStateOf<String?>(null) }
  var busy by remember { mutableStateOf(false) }

  fun complete(pin: String) {
    when (step) {
      PinFlowStep.VerifyOld -> {
        busy = true
        scope.launch {
          when (val result = lock.verifyPin(pin)) {
            is PinVerifyResult.Correct -> {
              if (verifyOnly) {
                busy = false
                onFinished()
                return@launch
              }
              step = PinFlowStep.EnterNew
              input = ""
              error = null
            }
            is PinVerifyResult.Wrong -> {
              input = ""
              error = context.getString(R.string.private_space_pin_wrong, result.remainingAttempts)
            }
            is PinVerifyResult.LockedOut -> {
              input = ""
              error =
                context.getString(
                  R.string.private_space_pin_locked,
                  (result.remainingMs / 1000L).coerceAtLeast(1L).toInt(),
                )
            }
          }
          busy = false
        }
      }

      PinFlowStep.EnterNew -> {
        firstPin = pin
        input = ""
        error = null
        step = PinFlowStep.ConfirmNew
      }

      PinFlowStep.ConfirmNew -> {
        if (pin == firstPin) {
          busy = true
          scope.launch {
            lock.setPin(pin)
            busy = false
            onFinished()
          }
        } else {
          input = ""
          firstPin = ""
          step = PinFlowStep.EnterNew
          error = context.getString(R.string.private_space_pin_mismatch)
        }
      }
    }
  }

  // System back walks back through the steps instead of leaving the screen.
  BackHandler(enabled = step != initialStep) {
    when (step) {
      PinFlowStep.ConfirmNew -> {
        step = PinFlowStep.EnterNew
        input = ""
        firstPin = ""
        error = null
      }
      PinFlowStep.EnterNew -> {
        if (initialStep == PinFlowStep.VerifyOld) {
          step = PinFlowStep.VerifyOld
          input = ""
          firstPin = ""
          error = null
        } else {
          onBack()
        }
      }
      else -> onBack()
    }
  }

  val isChange = newPinCopy
  val screenTitle =
    when (step) {
      PinFlowStep.VerifyOld -> title
      PinFlowStep.EnterNew ->
        if (isChange) stringResource(R.string.private_space_new_pin_title) else title
      PinFlowStep.ConfirmNew -> stringResource(R.string.private_space_confirm_title)
    }
  val subtitle =
    when (step) {
      PinFlowStep.VerifyOld -> stringResource(R.string.private_space_verify_subtitle)
      PinFlowStep.EnterNew ->
        if (isChange) {
          stringResource(R.string.private_space_new_pin_subtitle)
        } else {
          stringResource(R.string.private_space_setup_subtitle)
        }
      PinFlowStep.ConfirmNew -> stringResource(R.string.private_space_confirm_subtitle)
    }

  CollapsibleHeaderScreen(
    title = screenTitle,
    showBackButton = true,
    onBackClick = onBack,
    containerColor = MaterialTheme.colorScheme.surfaceContainer,
  ) { contentModifier ->
    Column(
      modifier =
        contentModifier
          .fillMaxSize()
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 24.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      Spacer(Modifier.height(28.dp))
      Icon(
        imageVector = Icons.Rounded.Lock,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(44.dp),
      )
      Spacer(Modifier.height(16.dp))
      Text(
        text = subtitle,
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
      )
      Spacer(Modifier.height(28.dp))
      PinDots(filled = input.length)
      Spacer(Modifier.height(16.dp))
      Text(
        text = error ?: "",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.error,
        textAlign = TextAlign.Center,
        minLines = 1,
      )
      Spacer(Modifier.height(20.dp))
      PinKeypad(
        enabled = !busy,
        canBackspace = input.isNotEmpty(),
        onDigit = { digit ->
          if (busy || input.length >= PrivateSpaceLock.PIN_LENGTH) return@PinKeypad
          val next = input + digit
          input = next
          if (next.length == PrivateSpaceLock.PIN_LENGTH) {
            complete(next)
          }
        },
        onBackspace = {
          if (!busy && input.isNotEmpty()) input = input.dropLast(1)
        },
      )
      Spacer(Modifier.height(32.dp))
    }
  }
}

// ---------------------------------------------------------------------------------------------
// Lock screen
// ---------------------------------------------------------------------------------------------

@Composable
private fun PrivateSpaceLockScreen(
  lock: PrivateSpaceLock,
  onUnlocked: () -> Unit,
  onBack: () -> Unit,
  onWiped: () -> Unit,
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  var input by remember { mutableStateOf("") }
  var error by remember { mutableStateOf<String?>(null) }
  var busy by remember { mutableStateOf(false) }
  var showForgotDialog by remember { mutableStateOf(false) }
  var lockoutRemaining by remember { mutableLongStateOf(lock.lockoutRemainingMs()) }
  val method = remember { lock.unlockMethod() }
  var verifyingRecovery by remember { mutableStateOf(false) }
  var resettingPin by remember { mutableStateOf(false) }

  val biometricAvailable =
    remember {
      BiometricManager.from(context)
        .canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK) ==
        BiometricManager.BIOMETRIC_SUCCESS
    }
  val biometricAllowed = biometricAvailable && method != UnlockMethod.PIN
  val startWithBiometric = method == UnlockMethod.BIOMETRIC && biometricAvailable
  var pinPadVisible by remember { mutableStateOf(!startWithBiometric) }

  LaunchedEffect(Unit) {
    while (true) {
      lockoutRemaining = lock.lockoutRemainingMs()
      delay(500)
    }
  }

  // When a lockout just expired, clear the stale countdown message.
  LaunchedEffect(lockoutRemaining > 0L) {
    if (lockoutRemaining <= 0L) error = null
  }

  fun submit(pin: String) {
    if (busy || lockoutRemaining > 0L) return
    busy = true
    scope.launch {
      when (val result = lock.verifyPin(pin)) {
        is PinVerifyResult.Correct -> {
          busy = false
          input = ""
          onUnlocked()
        }
        is PinVerifyResult.Wrong -> {
          input = ""
          error = context.getString(R.string.private_space_pin_wrong, result.remainingAttempts)
          busy = false
        }
        is PinVerifyResult.LockedOut -> {
          input = ""
          lockoutRemaining = result.remainingMs
          busy = false
        }
      }
    }
  }

  fun promptBiometric() {
    if (!biometricAllowed) return
    val activity = context.findFragmentActivity() ?: return
    val callback =
      object : BiometricPrompt.AuthenticationCallback() {
        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
          input = ""
          error = null
          onUnlocked()
        }
      }
    val prompt = BiometricPrompt(activity, ContextCompat.getMainExecutor(context), callback)
    val info =
      BiometricPrompt.PromptInfo.Builder()
        .setTitle(context.getString(R.string.private_space_biometric_title))
        .setSubtitle(context.getString(R.string.private_space_biometric_subtitle))
        .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK)
        .setNegativeButtonText(context.getString(R.string.private_space_biometric_negative))
        .build()
    runCatching { prompt.authenticate(info) }
  }

  // "Biometric only" opens the system prompt as soon as the lock screen appears.
  LaunchedEffect(Unit) {
    if (startWithBiometric) {
      delay(350)
      promptBiometric()
    }
  }

  BackHandler(enabled = verifyingRecovery) { verifyingRecovery = false }
  BackHandler(enabled = resettingPin) { resettingPin = false }

  if (resettingPin) {
    PinFlowScreen(
      title = stringResource(R.string.private_space_new_pin_title),
      initialStep = PinFlowStep.EnterNew,
      lock = lock,
      newPinCopy = true,
      onBack = { resettingPin = false },
      onFinished = {
        resettingPin = false
        onUnlocked()
      },
    )
    return
  }

  if (verifyingRecovery) {
    RecoveryVerifyScreen(
      lock = lock,
      onBack = { verifyingRecovery = false },
      onVerified = {
        verifyingRecovery = false
        resettingPin = true
      },
    )
    return
  }

  CollapsibleHeaderScreen(
    title = stringResource(R.string.private_space_title),
    showBackButton = true,
    onBackClick = onBack,
    containerColor = MaterialTheme.colorScheme.surfaceContainer,
  ) { contentModifier ->
    Column(
      modifier =
        contentModifier
          .fillMaxSize()
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 24.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      Spacer(Modifier.height(24.dp))
      Icon(
        imageVector = Icons.Rounded.Lock,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(40.dp),
      )
      Spacer(Modifier.height(12.dp))
      Text(
        text =
          stringResource(
            if (pinPadVisible) {
              R.string.private_space_unlock_subtitle
            } else {
              R.string.private_space_unlock_biometric_hint
            }
          ),
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
      )
      if (method == UnlockMethod.BIOMETRIC && !biometricAvailable) {
        Spacer(Modifier.height(8.dp))
        Text(
          text = stringResource(R.string.private_space_biometric_unavailable),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.outline,
          textAlign = TextAlign.Center,
        )
      }
      Spacer(Modifier.height(20.dp))
      if (pinPadVisible) {
        PinDots(filled = input.length)
        Spacer(Modifier.height(14.dp))
        Text(
          text =
            if (lockoutRemaining > 0L) {
              stringResource(
                R.string.private_space_pin_locked,
                (lockoutRemaining / 1000L).coerceAtLeast(1L).toInt(),
              )
            } else {
              error ?: ""
            },
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.error,
          textAlign = TextAlign.Center,
          minLines = 1,
        )
        Spacer(Modifier.height(8.dp))
        PinKeypad(
          enabled = !busy && lockoutRemaining <= 0L,
          canBackspace = input.isNotEmpty(),
          onDigit = { digit ->
            if (busy || lockoutRemaining > 0L || input.length >= PrivateSpaceLock.PIN_LENGTH) {
              return@PinKeypad
            }
            val next = input + digit
            input = next
            if (next.length == PrivateSpaceLock.PIN_LENGTH) {
              submit(next)
            }
          },
          onBackspace = {
            if (!busy && input.isNotEmpty()) input = input.dropLast(1)
          },
        )
        if (biometricAllowed) {
          Spacer(Modifier.height(8.dp))
          TextButton(onClick = { promptBiometric() }) {
            Icon(
              imageVector = Icons.Rounded.Fingerprint,
              contentDescription = null,
              modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.private_space_use_biometric))
          }
        }
      } else {
        Icon(
          imageVector = Icons.Rounded.Fingerprint,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(72.dp),
        )
        Spacer(Modifier.height(20.dp))
        Button(onClick = { promptBiometric() }, enabled = !busy) {
          Icon(
            imageVector = Icons.Rounded.Fingerprint,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
          )
          Spacer(Modifier.width(8.dp))
          Text(stringResource(R.string.private_space_use_biometric))
        }
        Spacer(Modifier.height(4.dp))
        TextButton(
          onClick = {
            input = ""
            error = null
            pinPadVisible = true
          }
        ) {
          Text(stringResource(R.string.private_space_use_pin))
        }
      }
      Spacer(Modifier.height(4.dp))
      TextButton(
        onClick = {
          if (lock.hasRecovery()) {
            verifyingRecovery = true
          } else {
            showForgotDialog = true
          }
        }
      ) {
        Text(stringResource(R.string.private_space_forgot_pin))
      }
      Spacer(Modifier.height(24.dp))
    }
  }

  if (showForgotDialog) {
    AlertDialog(
      onDismissRequest = { showForgotDialog = false },
      title = { Text(stringResource(R.string.private_space_forgot_title)) },
      text = { Text(stringResource(R.string.private_space_forgot_message)) },
      confirmButton = {
        TextButton(
          onClick = {
            showForgotDialog = false
            scope.launch {
              PrivateSpaceRepository.deleteAll(context)
              lock.reset()
              input = ""
              error = null
              lockoutRemaining = 0L
              onWiped()
            }
          }
        ) {
          Text(
            text = stringResource(R.string.private_space_wipe_confirm),
            color = MaterialTheme.colorScheme.error,
          )
        }
      },
      dismissButton = {
        TextButton(onClick = { showForgotDialog = false }) {
          Text(stringResource(R.string.generic_cancel))
        }
      },
    )
  }
}

// ---------------------------------------------------------------------------------------------
// Vault
// ---------------------------------------------------------------------------------------------

private enum class VaultLockFlow {
  None,
  ChangePin,
  VerifyForRecovery,
  SetupRecovery,
}

@Composable
private fun PrivateSpaceVaultScreen(
  lock: PrivateSpaceLock,
  onBack: () -> Unit,
  onLockNow: () -> Unit,
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val navBarHeight = LocalNavigationBarHeight.current

  var items by remember { mutableStateOf<List<PrivateVideo>?>(null) }
  var reloadKey by remember { mutableIntStateOf(0) }
  var pickerOpen by remember { mutableStateOf(false) }
  var lockFlow by remember { mutableStateOf(VaultLockFlow.None) }
  var unlockMethod by remember { mutableStateOf(lock.unlockMethod()) }
  var showUnlockMethodDialog by remember { mutableStateOf(false) }
  var pendingDelete by remember { mutableStateOf<List<PrivateVideo>?>(null) }
  var pendingRestore by remember { mutableStateOf<List<PrivateVideo>?>(null) }
  var importSummary by remember { mutableStateOf<ImportSummary?>(null) }
  var menuOpen by remember { mutableStateOf(false) }
  var openFolder by remember { mutableStateOf<String?>(null) }
  var selectionMode by remember { mutableStateOf(false) }
  var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
  var busy by remember { mutableStateOf(false) }
  var busyDone by remember { mutableIntStateOf(0) }
  var busyTotal by remember { mutableIntStateOf(0) }

  fun clearSelection() {
    selectionMode = false
    selectedIds = emptySet()
  }

  LaunchedEffect(reloadKey) {
    items = PrivateSpaceRepository.listVideos(context)
  }

  BackHandler(
    enabled = pickerOpen || lockFlow != VaultLockFlow.None || openFolder != null || selectionMode
  ) {
    when {
      lockFlow != VaultLockFlow.None -> lockFlow = VaultLockFlow.None
      pickerOpen -> pickerOpen = false
      selectionMode -> clearSelection()
      else -> openFolder = null
    }
  }

  if (lockFlow != VaultLockFlow.None) {
    when (lockFlow) {
      VaultLockFlow.ChangePin ->
        PinFlowScreen(
          title = stringResource(R.string.private_space_change_pin_title),
          initialStep = PinFlowStep.VerifyOld,
          lock = lock,
          onBack = { lockFlow = VaultLockFlow.None },
          onFinished = {
            lockFlow = VaultLockFlow.None
            Toast.makeText(context, R.string.private_space_pin_changed, Toast.LENGTH_SHORT)
              .show()
          },
        )

      VaultLockFlow.VerifyForRecovery ->
        PinFlowScreen(
          title = stringResource(R.string.private_space_verify_pin_title),
          initialStep = PinFlowStep.VerifyOld,
          lock = lock,
          verifyOnly = true,
          onBack = { lockFlow = VaultLockFlow.None },
          onFinished = { lockFlow = VaultLockFlow.SetupRecovery },
        )

      VaultLockFlow.SetupRecovery ->
        RecoverySetupScreen(
          lock = lock,
          allowSkip = false,
          onBack = { lockFlow = VaultLockFlow.None },
          onFinished = { lockFlow = VaultLockFlow.None },
        )

      VaultLockFlow.None -> Unit
    }
    return
  }

  if (pickerOpen) {
    PrivateSpacePickerScreen(
      onBack = { pickerOpen = false },
      onFinished = { summary ->
        pickerOpen = false
        importSummary = summary
        reloadKey++
      },
    )
    return
  }

  val unknownFolder = stringResource(R.string.private_space_unknown_folder)
  val grouped =
    remember(items, unknownFolder) {
      items
        ?.groupBy { it.folder.ifBlank { unknownFolder } }
        ?.toList()
        ?.sortedByDescending { (_, videos) -> videos.maxOf { it.addedAt } }
    }
  // A folder that vanished (last video deleted/restored) falls back to the folder overview.
  val activeFolder = openFolder?.takeIf { folder -> grouped?.any { it.first == folder } == true }

  val allIds = items.orEmpty().map { it.id }.toSet()
  val allSelected = allIds.isNotEmpty() && allIds.all { it in selectedIds }
  val title =
    when {
      selectionMode -> stringResource(R.string.private_space_selected_title, selectedIds.size)
      activeFolder != null -> activeFolder
      else -> stringResource(R.string.private_space_title)
    }

  CollapsibleHeaderScreen(
    title = title,
    showBackButton = true,
    onBackClick = {
      when {
        selectionMode -> clearSelection()
        activeFolder != null -> openFolder = null
        else -> onBack()
      }
    },
    containerColor = MaterialTheme.colorScheme.surfaceContainer,
    actions = {
      if (selectionMode) {
        TextButton(
          onClick = { selectedIds = if (allSelected) emptySet() else allIds },
        ) {
          Text(
            stringResource(
              if (allSelected) {
                R.string.private_space_picker_clear_all
              } else {
                R.string.private_space_picker_select_all
              }
            )
          )
        }
      } else {
        Box {
          IconButton(onClick = { menuOpen = true }) {
            Icon(
              imageVector = Icons.Rounded.MoreVert,
              contentDescription = stringResource(R.string.private_space_more),
            )
          }
          DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            DropdownMenuItem(
              text = { Text(stringResource(R.string.private_space_change_pin_title)) },
              onClick = {
                menuOpen = false
                lockFlow = VaultLockFlow.ChangePin
              },
            )
            DropdownMenuItem(
              text = { Text(stringResource(R.string.private_space_unlock_method)) },
              onClick = {
                menuOpen = false
                showUnlockMethodDialog = true
              },
            )
            DropdownMenuItem(
              text = { Text(stringResource(R.string.private_space_recovery_title)) },
              onClick = {
                menuOpen = false
                lockFlow = VaultLockFlow.VerifyForRecovery
              },
            )
            DropdownMenuItem(
              text = { Text(stringResource(R.string.private_space_lock_now)) },
              onClick = {
                menuOpen = false
                onLockNow()
              },
            )
          }
        }
      }
    },
    floatingActionButton = {
      if (!pickerOpen && !selectionMode) {
        ExtendedFloatingActionButton(
          onClick = { pickerOpen = true },
          icon = { Icon(Icons.Rounded.Add, contentDescription = null) },
          text = { Text(stringResource(R.string.private_space_add)) },
        )
      }
    },
  ) { contentModifier ->
    Box(modifier = contentModifier.fillMaxSize()) {
      val current = items
      val groups = grouped
      when {
        current == null || groups == null ->
          CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))

        current.isEmpty() ->
          PrivateSpaceEmptyState(modifier = Modifier.align(Alignment.Center))

        activeFolder == null ->
          LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            contentPadding =
              PaddingValues(
                top = 8.dp,
                bottom = navBarHeight + 96.dp,
              ),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            item(key = "note") { PrivateSpaceNote() }
            items(groups, key = { it.first }) { (folder, videos) ->
              val folderIds = remember(videos) { videos.map { it.id }.toSet() }
              PrivateFolderRow(
                folder = folder,
                videos = videos,
                selectionMode = selectionMode,
                selectedCount = videos.count { it.id in selectedIds },
                onClick = {
                  if (selectionMode) {
                    val allInFolder = folderIds.all { it in selectedIds }
                    selectedIds =
                      if (allInFolder) selectedIds - folderIds else selectedIds + folderIds
                  } else {
                    openFolder = folder
                  }
                },
                onLongClick = {
                  if (!selectionMode) {
                    selectionMode = true
                    selectedIds = folderIds
                  }
                },
              )
            }
          }

        else -> {
          val videos = groups.first { it.first == activeFolder }.second
          LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            contentPadding =
              PaddingValues(
                top = 8.dp,
                bottom = navBarHeight + 96.dp,
              ),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            item(key = "note") { PrivateSpaceNote() }
            items(videos, key = { it.id }) { item ->
              PrivateVideoRow(
                item = item,
                selectionMode = selectionMode,
                selected = item.id in selectedIds,
                onPlay = {
                  val file = PrivateSpaceRepository.videoFile(context, item)
                  if (file.exists() && file.length() > 0L) {
                    MediaUtils.playFile(
                      file.absolutePath,
                      context,
                      HistoryManager.PRIVATE_SPACE_LAUNCH_SOURCE,
                    )
                  } else {
                    Toast.makeText(context, R.string.private_space_file_missing, Toast.LENGTH_SHORT)
                      .show()
                    reloadKey++
                  }
                },
                onToggleSelect = {
                  selectedIds =
                    if (item.id in selectedIds) selectedIds - item.id else selectedIds + item.id
                },
                onLongClick = {
                  if (!selectionMode) {
                    selectionMode = true
                    selectedIds = setOf(item.id)
                  }
                },
                onRestore = { pendingRestore = listOf(item) },
                onDelete = { pendingDelete = listOf(item) },
              )
            }
          }
        }
      }

      if (selectionMode && current != null && current.isNotEmpty()) {
        Box(
          modifier =
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = navBarHeight)
        ) {
          Surface(
            modifier = Modifier.fillMaxWidth(),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 3.dp,
            shadowElevation = 6.dp,
          ) {
            Row(
              modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
              horizontalArrangement = Arrangement.spacedBy(12.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Button(
                onClick = { pendingRestore = current.filter { it.id in selectedIds } },
                enabled = selectedIds.isNotEmpty() && !busy,
                modifier = Modifier.weight(1f),
              ) {
                Text(stringResource(R.string.private_space_restore_action))
              }
              TextButton(
                onClick = { pendingDelete = current.filter { it.id in selectedIds } },
                enabled = selectedIds.isNotEmpty() && !busy,
              ) {
                Text(
                  text = stringResource(R.string.private_space_delete_action),
                  color =
                    MaterialTheme.colorScheme.error.copy(
                      alpha = if (selectedIds.isNotEmpty()) 1f else 0.38f
                    ),
                )
              }
            }
          }
        }
      }
    }
  }

  pendingRestore?.let { targets ->
    val single = targets.singleOrNull()
    AlertDialog(
      onDismissRequest = { pendingRestore = null },
      title = {
        Text(
          if (single != null) {
            stringResource(R.string.private_space_restore_title)
          } else {
            stringResource(R.string.private_space_bulk_restore_title, targets.size)
          }
        )
      },
      text = {
        Text(
          if (single != null) {
            stringResource(
              R.string.private_space_restore_message,
              single.displayName,
              PrivateSpaceRepository.restoreTargetLabel(single),
            )
          } else {
            stringResource(R.string.private_space_bulk_restore_message, targets.size)
          }
        )
      },
      confirmButton = {
        TextButton(
          onClick = {
            pendingRestore = null
            scope.launch {
              busy = true
              busyTotal = targets.size
              busyDone = 0
              var okCount = 0
              var failCount = 0
              val destinations = LinkedHashSet<String>()
              for (video in targets) {
                val destination = PrivateSpaceRepository.restoreVideo(context, video)
                if (destination != null) {
                  okCount++
                  destinations += destination
                } else {
                  failCount++
                }
                busyDone++
              }
              busy = false
              clearSelection()
              reloadKey++
              val message =
                when {
                  targets.size == 1 && okCount == 1 ->
                    context.getString(R.string.private_space_restore_done, destinations.first())
                  targets.size == 1 ->
                    context.getString(R.string.private_space_restore_failed)
                  failCount == 0 && destinations.size == 1 ->
                    context.getString(
                      R.string.private_space_bulk_restore_done_to,
                      okCount,
                      destinations.first(),
                    )
                  failCount == 0 ->
                    context.getString(R.string.private_space_bulk_restore_done, okCount)
                  okCount == 0 -> context.getString(R.string.private_space_restore_failed)
                  else ->
                    context.getString(
                      R.string.private_space_bulk_restore_partial,
                      okCount,
                      failCount,
                    )
                }
              Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            }
          }
        ) {
          Text(stringResource(R.string.private_space_restore_action))
        }
      },
      dismissButton = {
        TextButton(onClick = { pendingRestore = null }) {
          Text(stringResource(R.string.generic_cancel))
        }
      },
    )
  }

  pendingDelete?.let { targets ->
    val single = targets.singleOrNull()
    AlertDialog(
      onDismissRequest = { pendingDelete = null },
      title = {
        Text(
          if (single != null) {
            stringResource(R.string.private_space_delete_title)
          } else {
            stringResource(R.string.private_space_bulk_delete_title, targets.size)
          }
        )
      },
      text = {
        Text(
          if (single != null) {
            stringResource(R.string.private_space_delete_message, single.displayName)
          } else {
            stringResource(R.string.private_space_bulk_delete_message, targets.size)
          }
        )
      },
      confirmButton = {
        TextButton(
          onClick = {
            pendingDelete = null
            scope.launch {
              busy = true
              busyTotal = targets.size
              busyDone = 0
              var okCount = 0
              var failCount = 0
              for (video in targets) {
                if (PrivateSpaceRepository.deleteVideo(context, video)) {
                  okCount++
                } else {
                  failCount++
                }
                busyDone++
              }
              busy = false
              clearSelection()
              reloadKey++
              val message =
                when {
                  targets.size == 1 && okCount == 1 ->
                    context.getString(R.string.private_space_delete_done)
                  targets.size == 1 ->
                    context.getString(R.string.private_space_delete_failed)
                  failCount == 0 ->
                    context.getString(R.string.private_space_bulk_delete_done, okCount)
                  okCount == 0 -> context.getString(R.string.private_space_delete_failed)
                  else ->
                    context.getString(
                      R.string.private_space_bulk_delete_partial,
                      okCount,
                      failCount,
                    )
                }
              Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            }
          }
        ) {
          Text(
            text = stringResource(R.string.private_space_delete_action),
            color = MaterialTheme.colorScheme.error,
          )
        }
      },
      dismissButton = {
        TextButton(onClick = { pendingDelete = null }) {
          Text(stringResource(R.string.generic_cancel))
        }
      },
    )
  }

  if (busy) {
    AlertDialog(
      onDismissRequest = {},
      title = { Text(stringResource(R.string.private_space_working_title)) },
      text = {
        Row(verticalAlignment = Alignment.CenterVertically) {
          CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
          Spacer(Modifier.width(12.dp))
          Text(stringResource(R.string.private_space_working_progress, busyDone, busyTotal))
        }
      },
      confirmButton = {},
    )
  }

  importSummary?.let { summary ->
    AlertDialog(
      onDismissRequest = { importSummary = null },
      title = { Text(stringResource(R.string.private_space_import_result_title)) },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            stringResource(R.string.private_space_import_result_message, summary.imported),
          )
          if (summary.deleteFailed > 0) {
            Text(
              text =
                stringResource(
                  R.string.private_space_import_result_delete_failed,
                  summary.deleteFailed,
                ),
              color = MaterialTheme.colorScheme.error,
            )
          }
          if (summary.failed > 0) {
            Text(
              text = stringResource(R.string.private_space_import_result_failed, summary.failed),
              color = MaterialTheme.colorScheme.error,
            )
          }
        }
      },
      confirmButton = {
        TextButton(onClick = { importSummary = null }) {
          Text(stringResource(R.string.close))
        }
      },
    )
  }

  if (showUnlockMethodDialog) {
    UnlockMethodDialog(
      current = unlockMethod,
      onDismiss = { showUnlockMethodDialog = false },
      onSelect = { method ->
        lock.setUnlockMethod(method)
        unlockMethod = method
        showUnlockMethodDialog = false
        Toast.makeText(context, R.string.private_space_unlock_method_updated, Toast.LENGTH_SHORT)
          .show()
      },
    )
  }
}

@Composable
private fun PrivateSpaceEmptyState(modifier: Modifier = Modifier) {
  Column(
    modifier = modifier.padding(horizontal = 32.dp, vertical = 24.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Icon(
      imageVector = Icons.Rounded.Lock,
      contentDescription = null,
      tint = MaterialTheme.colorScheme.outline,
      modifier = Modifier.size(52.dp),
    )
    Spacer(Modifier.height(16.dp))
    Text(
      text = stringResource(R.string.private_space_vault_empty_title),
      style = MaterialTheme.typography.titleMedium,
      fontWeight = FontWeight.SemiBold,
    )
    Spacer(Modifier.height(8.dp))
    Text(
      text = stringResource(R.string.private_space_vault_empty_desc),
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      textAlign = TextAlign.Center,
    )
    Spacer(Modifier.height(16.dp))
    Text(
      text = stringResource(R.string.private_space_vault_note),
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.outline,
      textAlign = TextAlign.Center,
    )
  }
}

@Composable
private fun PrivateSpaceNote() {
  Text(
    text = stringResource(R.string.private_space_vault_note),
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.outline,
    modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
  )
}

@Composable
private fun PrivateThumbnail(
  item: PrivateVideo,
  modifier: Modifier = Modifier,
  iconSize: Dp = 26.dp,
) {
  val context = LocalContext.current
  var bitmap by remember(item.id) { mutableStateOf<ImageBitmap?>(null) }
  LaunchedEffect(item.id) {
    bitmap =
      withContext(Dispatchers.IO) {
        val file = PrivateSpaceRepository.ensureThumbnail(context, item) ?: return@withContext null
        runCatching { BitmapFactory.decodeFile(file.absolutePath)?.asImageBitmap() }.getOrNull()
      }
  }
  Box(
    modifier = modifier.background(MaterialTheme.colorScheme.secondaryContainer),
    contentAlignment = Alignment.Center,
  ) {
    val image = bitmap
    if (image != null) {
      Image(
        bitmap = image,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxSize(),
      )
    } else {
      Icon(
        imageVector = Icons.Rounded.VideoLibrary,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = Modifier.size(iconSize),
      )
    }
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PrivateFolderRow(
  folder: String,
  videos: List<PrivateVideo>,
  selectionMode: Boolean,
  selectedCount: Int,
  onClick: () -> Unit,
  onLongClick: () -> Unit,
) {
  val totalSize = remember(videos) { videos.sumOf { it.sizeBytes } }
  val allSelected = videos.isNotEmpty() && selectedCount == videos.size
  val checkState =
    when {
      allSelected -> ToggleableState.On
      selectedCount > 0 -> ToggleableState.Indeterminate
      else -> ToggleableState.Off
    }
  Card(
    modifier = Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = onLongClick),
    colors =
      CardDefaults.cardColors(
        containerColor =
          if (selectionMode && selectedCount > 0) {
            MaterialTheme.colorScheme.secondaryContainer
          } else {
            MaterialTheme.colorScheme.surface
          }
      ),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      if (selectionMode) {
        TriStateCheckbox(state = checkState, onClick = onClick)
      }
      PrivateThumbnail(
        item = videos.first(),
        modifier = Modifier.size(width = 88.dp, height = 50.dp).clip(RoundedCornerShape(10.dp)),
        iconSize = 22.dp,
      )
      Spacer(Modifier.width(12.dp))
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = folder,
          style = MaterialTheme.typography.bodyLarge,
          fontWeight = FontWeight.Medium,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text =
            stringResource(
              R.string.private_space_folder_summary,
              videos.size,
              MediaFormatter.formatFileSize(totalSize),
            ) +
              if (selectionMode && selectedCount > 0) {
                " · " + stringResource(R.string.private_space_picker_selected_count, selectedCount)
              } else {
                ""
              },
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.outline,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      if (!selectionMode) {
        Icon(
          imageVector = Icons.Rounded.ChevronRight,
          contentDescription = stringResource(R.string.private_space_open_folder, folder),
          tint = MaterialTheme.colorScheme.outline,
        )
      }
    }
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PrivateVideoRow(
  item: PrivateVideo,
  selectionMode: Boolean,
  selected: Boolean,
  onPlay: () -> Unit,
  onToggleSelect: () -> Unit,
  onLongClick: () -> Unit,
  onRestore: () -> Unit,
  onDelete: () -> Unit,
) {
  var menuOpen by remember(item.id) { mutableStateOf(false) }
  val added =
    remember(item.addedAt) {
      SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(item.addedAt))
    }

  Card(
    modifier =
      Modifier.fillMaxWidth()
        .combinedClickable(
          onClick = { if (selectionMode) onToggleSelect() else onPlay() },
          onLongClick = onLongClick,
        ),
    colors =
      CardDefaults.cardColors(
        containerColor =
          if (selected) {
            MaterialTheme.colorScheme.secondaryContainer
          } else {
            MaterialTheme.colorScheme.surface
          }
      ),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(start = 12.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      if (selectionMode) {
        Checkbox(checked = selected, onCheckedChange = { onToggleSelect() })
      }
      Box(
        modifier = Modifier.size(width = 104.dp, height = 58.dp).clip(RoundedCornerShape(10.dp)),
      ) {
        PrivateThumbnail(item = item, modifier = Modifier.fillMaxSize())
        if (item.durationMs > 0L) {
          Text(
            text = MediaFormatter.formatDuration(item.durationMs),
            style = MaterialTheme.typography.labelSmall,
            color = Color.White,
            maxLines = 1,
            modifier =
              Modifier.align(Alignment.BottomEnd)
                .padding(4.dp)
                .background(Color.Black.copy(alpha = 0.62f), RoundedCornerShape(4.dp))
                .padding(horizontal = 4.dp, vertical = 1.dp),
          )
        }
      }
      Spacer(Modifier.width(12.dp))
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = item.displayName,
          style = MaterialTheme.typography.bodyMedium,
          fontWeight = FontWeight.Medium,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(2.dp))
        Text(
          text = "${MediaFormatter.formatFileSize(item.sizeBytes)} · $added",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.outline,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      if (!selectionMode) {
        Box {
          IconButton(onClick = { menuOpen = true }) {
            Icon(
              imageVector = Icons.Rounded.MoreVert,
              contentDescription = stringResource(R.string.private_space_more),
            )
          }
          DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            DropdownMenuItem(
              text = { Text(stringResource(R.string.private_space_play)) },
              onClick = {
                menuOpen = false
                onPlay()
              },
            )
            DropdownMenuItem(
              text = { Text(stringResource(R.string.private_space_restore_action)) },
              onClick = {
                menuOpen = false
                onRestore()
              },
            )
            DropdownMenuItem(
              text = { Text(stringResource(R.string.private_space_delete_action)) },
              leadingIcon = {
                Icon(
                  imageVector = Icons.Rounded.DeleteOutline,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.error,
                )
              },
              onClick = {
                menuOpen = false
                onDelete()
              },
            )
          }
        }
      }
    }
  }
}

// ---------------------------------------------------------------------------------------------

@Composable
private fun PinDots(filled: Int) {
  Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
    repeat(PrivateSpaceLock.PIN_LENGTH) { index ->
      val isFilled = index < filled
      Box(
        modifier =
          Modifier
            .size(16.dp)
            .clip(CircleShape)
            .background(
              if (isFilled) {
                MaterialTheme.colorScheme.primary
              } else {
                MaterialTheme.colorScheme.surfaceContainerHighest
              }
            ),
      )
    }
  }
}

@Composable
private fun PinKeypad(
  enabled: Boolean,
  canBackspace: Boolean,
  onDigit: (Char) -> Unit,
  onBackspace: () -> Unit,
) {
  Column(
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    listOf("123", "456", "789").forEach { row ->
      Row(horizontalArrangement = Arrangement.spacedBy(22.dp)) {
        row.forEach { digit ->
          PinKey(label = digit.toString(), enabled = enabled) { onDigit(digit) }
        }
      }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(22.dp)) {
      Spacer(Modifier.size(68.dp))
      PinKey(label = "0", enabled = enabled) { onDigit('0') }
      Box(modifier = Modifier.size(68.dp), contentAlignment = Alignment.Center) {
        IconButton(
          onClick = onBackspace,
          enabled = enabled && canBackspace,
          modifier = Modifier.size(68.dp),
        ) {
          Icon(
            imageVector = Icons.AutoMirrored.Rounded.Backspace,
            contentDescription = stringResource(R.string.private_space_pin_backspace),
          )
        }
      }
    }
  }
}

@Composable
private fun PinKey(label: String, enabled: Boolean, onClick: () -> Unit) {
  val bg = MaterialTheme.colorScheme.surfaceContainerHighest
  Box(
    modifier =
      Modifier
        .size(68.dp)
        .clip(CircleShape)
        .background(if (enabled) bg else bg.copy(alpha = 0.45f))
        .clickable(enabled = enabled, onClick = onClick),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.headlineSmall,
      fontSize = 26.sp,
      fontWeight = FontWeight.Medium,
    )
  }
}

// ---------------------------------------------------------------------------------------------
// Unlock method and security question (recovery)
// ---------------------------------------------------------------------------------------------

@Composable
private fun UnlockMethodDialog(
  current: UnlockMethod,
  onDismiss: () -> Unit,
  onSelect: (UnlockMethod) -> Unit,
) {
  val context = LocalContext.current
  val biometricAvailable =
    remember {
      BiometricManager.from(context)
        .canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK) ==
        BiometricManager.BIOMETRIC_SUCCESS
    }
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.private_space_unlock_method)) },
    text = {
      Column {
        UnlockMethodRow(
          labelRes = R.string.private_space_unlock_method_both,
          selected = current == UnlockMethod.PIN_AND_BIOMETRIC,
          enabled = true,
        ) {
          onSelect(UnlockMethod.PIN_AND_BIOMETRIC)
        }
        UnlockMethodRow(
          labelRes = R.string.private_space_unlock_method_pin,
          selected = current == UnlockMethod.PIN,
          enabled = true,
        ) {
          onSelect(UnlockMethod.PIN)
        }
        UnlockMethodRow(
          labelRes = R.string.private_space_unlock_method_biometric,
          selected = current == UnlockMethod.BIOMETRIC,
          enabled = biometricAvailable,
        ) {
          onSelect(UnlockMethod.BIOMETRIC)
        }
        if (!biometricAvailable) {
          Text(
            text = stringResource(R.string.private_space_biometric_unavailable),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.outline,
            modifier = Modifier.padding(top = 4.dp),
          )
        }
      }
    },
    confirmButton = {
      TextButton(onClick = onDismiss) {
        Text(stringResource(R.string.generic_cancel))
      }
    },
  )
}

@Composable
private fun UnlockMethodRow(
  labelRes: Int,
  selected: Boolean,
  enabled: Boolean,
  onClick: () -> Unit,
) {
  Row(
    modifier =
      Modifier.fillMaxWidth()
        .clickable(enabled = enabled, onClick = onClick)
        .padding(vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    RadioButton(selected = selected, onClick = onClick, enabled = enabled)
    Text(
      text = stringResource(labelRes),
      style = MaterialTheme.typography.bodyLarge,
      color =
        if (enabled) {
          MaterialTheme.colorScheme.onSurface
        } else {
          MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
        },
    )
  }
}

private data class RecoveryDraft(
  val questionIndex: Int,
  val customQuestion: String = "",
  val answer: String = "",
  val original: PrivateSpaceLock.RecoveryEntry? = null,
)

@Composable
internal fun RecoverySetupScreen(
  lock: PrivateSpaceLock,
  allowSkip: Boolean,
  onBack: () -> Unit,
  onFinished: () -> Unit,
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val presetQuestions =
    listOf(
      stringResource(R.string.private_space_recovery_q_pet),
      stringResource(R.string.private_space_recovery_q_nickname),
      stringResource(R.string.private_space_recovery_q_city),
      stringResource(R.string.private_space_recovery_q_school),
      stringResource(R.string.private_space_recovery_q_movie),
      stringResource(R.string.private_space_recovery_q_friend),
      stringResource(R.string.private_space_recovery_q_phone),
      stringResource(R.string.private_space_recovery_q_book),
    )
  val maxQuestions = PrivateSpaceLock.MAX_RECOVERY_QUESTIONS
  val drafts = remember {
    mutableStateListOf<RecoveryDraft>().apply {
      val existing = lock.recoveryEntries()
      if (existing.isEmpty()) {
        add(RecoveryDraft(questionIndex = 0))
      } else {
        existing.forEach { entry ->
          val presetIndex = presetQuestions.indexOf(entry.question)
          if (presetIndex >= 0) {
            add(RecoveryDraft(questionIndex = presetIndex, original = entry))
          } else {
            add(
              RecoveryDraft(
                questionIndex = presetQuestions.size,
                customQuestion = entry.question,
                original = entry,
              )
            )
          }
        }
      }
    }
  }
  var error by remember { mutableStateOf<String?>(null) }
  var busy by remember { mutableStateOf(false) }

  fun questionOf(draft: RecoveryDraft): String =
    if (draft.questionIndex < presetQuestions.size) {
      presetQuestions[draft.questionIndex]
    } else {
      draft.customQuestion.trim()
    }

  fun save() {
    if (busy) return
    val inputs = mutableListOf<PrivateSpaceLock.RecoveryInput>()
    val seen = HashSet<String>()
    var hasEmpty = false
    var hasDuplicate = false
    for (draft in drafts) {
      val question = questionOf(draft)
      val keep =
        draft.original != null &&
          draft.answer.isBlank() &&
          draft.original.question == question
      if (question.isBlank() || (!keep && draft.answer.isBlank())) {
        hasEmpty = true
        continue
      }
      if (!seen.add(question)) {
        hasDuplicate = true
        continue
      }
      inputs.add(PrivateSpaceLock.RecoveryInput(question, draft.answer, draft.original))
    }
    when {
      hasEmpty || inputs.isEmpty() -> {
        error = context.getString(R.string.private_space_recovery_empty)
        return
      }
      hasDuplicate -> {
        error = context.getString(R.string.private_space_recovery_duplicate)
        return
      }
    }
    busy = true
    scope.launch {
      lock.setRecovery(inputs)
      busy = false
      Toast.makeText(context, R.string.private_space_recovery_saved, Toast.LENGTH_SHORT).show()
      onFinished()
    }
  }

  BackHandler { onBack() }

  CollapsibleHeaderScreen(
    title = stringResource(R.string.private_space_recovery_title),
    showBackButton = true,
    onBackClick = onBack,
    containerColor = MaterialTheme.colorScheme.surfaceContainer,
  ) { contentModifier ->
    Column(
      modifier =
        contentModifier
          .fillMaxSize()
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 24.dp),
    ) {
      Spacer(Modifier.height(8.dp))
      Text(
        text = stringResource(R.string.private_space_recovery_subtitle, maxQuestions),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Spacer(Modifier.height(16.dp))
      drafts.forEachIndexed { index, draft ->
        RecoveryDraftCard(
          index = index,
          draft = draft,
          presetQuestions = presetQuestions,
          canRemove = drafts.size > 1,
          onQuestionSelected = { selected ->
            drafts[index] =
              draft.copy(
                questionIndex = selected,
                customQuestion = if (selected == presetQuestions.size) draft.customQuestion else "",
              )
            error = null
          },
          onCustomQuestionChange = {
            drafts[index] = draft.copy(customQuestion = it)
            error = null
          },
          onAnswerChange = {
            drafts[index] = draft.copy(answer = it)
            error = null
          },
          onRemove = {
            drafts.removeAt(index)
            error = null
          },
        )
        Spacer(Modifier.height(12.dp))
      }
      if (drafts.size < maxQuestions) {
        OutlinedButton(
          onClick = {
            val used = drafts.map { it.questionIndex }.toSet()
            val nextIndex = presetQuestions.indices.firstOrNull { it !in used } ?: presetQuestions.size
            drafts.add(RecoveryDraft(questionIndex = nextIndex))
            error = null
          },
          modifier = Modifier.fillMaxWidth(),
        ) {
          Icon(
            imageVector = Icons.Rounded.Add,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
          )
          Spacer(Modifier.width(6.dp))
          Text(stringResource(R.string.private_space_recovery_add))
        }
      } else {
        Text(
          text = stringResource(R.string.private_space_recovery_limit, maxQuestions),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.outline,
        )
      }
      Spacer(Modifier.height(12.dp))
      Text(
        text = error ?: stringResource(R.string.private_space_recovery_answer_note),
        style = MaterialTheme.typography.bodySmall,
        color =
          if (error != null) {
            MaterialTheme.colorScheme.error
          } else {
            MaterialTheme.colorScheme.outline
          },
      )
      Spacer(Modifier.height(12.dp))
      Button(onClick = { save() }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.save))
      }
      if (allowSkip) {
        Spacer(Modifier.height(4.dp))
        TextButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) {
          Text(stringResource(R.string.private_space_recovery_skip))
        }
        Text(
          text = stringResource(R.string.private_space_recovery_skip_hint),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.outline,
        )
      }
      Spacer(Modifier.height(32.dp))
    }
  }
}

@Composable
private fun RecoveryDraftCard(
  index: Int,
  draft: RecoveryDraft,
  presetQuestions: List<String>,
  canRemove: Boolean,
  onQuestionSelected: (Int) -> Unit,
  onCustomQuestionChange: (String) -> Unit,
  onAnswerChange: (String) -> Unit,
  onRemove: () -> Unit,
) {
  val customIndex = presetQuestions.size
  val isCustom = draft.questionIndex >= customIndex
  val currentQuestion =
    if (isCustom) draft.customQuestion.trim() else presetQuestions.getOrElse(draft.questionIndex) { "" }
  val hasSavedAnswer = draft.original != null && draft.original.question == currentQuestion
  var menuExpanded by remember { mutableStateOf(false) }

  Surface(
    modifier = Modifier.fillMaxWidth(),
    shape = RoundedCornerShape(14.dp),
    color = MaterialTheme.colorScheme.surfaceContainerHigh,
  ) {
    Column(modifier = Modifier.padding(16.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
          text = stringResource(R.string.private_space_recovery_question_n, index + 1),
          style = MaterialTheme.typography.labelLarge,
          color = MaterialTheme.colorScheme.primary,
          modifier = Modifier.weight(1f),
        )
        if (canRemove) {
          TextButton(
            onClick = onRemove,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
          ) {
            Icon(
              imageVector = Icons.Rounded.DeleteOutline,
              contentDescription = null,
              modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text(stringResource(R.string.private_space_recovery_remove))
          }
        }
      }
      Spacer(Modifier.height(8.dp))
      Box {
        Row(
          modifier =
            Modifier.fillMaxWidth()
              .clip(RoundedCornerShape(10.dp))
              .background(MaterialTheme.colorScheme.surfaceContainer)
              .clickable { menuExpanded = true }
              .padding(horizontal = 12.dp, vertical = 12.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text =
              if (isCustom) {
                stringResource(R.string.private_space_recovery_custom_question)
              } else {
                presetQuestions.getOrElse(draft.questionIndex) { "" }
              },
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f),
          )
          Icon(
            imageVector = Icons.Rounded.ArrowDropDown,
            contentDescription = null,
            modifier = Modifier.size(22.dp),
          )
        }
        DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
          presetQuestions.forEachIndexed { i, question ->
            DropdownMenuItem(
              text = { Text(question) },
              onClick = {
                menuExpanded = false
                onQuestionSelected(i)
              },
            )
          }
          DropdownMenuItem(
            text = { Text(stringResource(R.string.private_space_recovery_custom_question)) },
            onClick = {
              menuExpanded = false
              onQuestionSelected(customIndex)
            },
          )
        }
      }
      if (isCustom) {
        OutlinedTextField(
          value = draft.customQuestion,
          onValueChange = onCustomQuestionChange,
          modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
          label = { Text(stringResource(R.string.private_space_recovery_custom_hint)) },
          singleLine = true,
        )
      }
      Spacer(Modifier.height(8.dp))
      OutlinedTextField(
        value = draft.answer,
        onValueChange = onAnswerChange,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.private_space_recovery_answer_label)) },
        placeholder = {
          Text(
            stringResource(
              if (hasSavedAnswer) {
                R.string.private_space_recovery_answer_keep
              } else {
                R.string.private_space_recovery_answer_hint
              }
            )
          )
        },
        singleLine = true,
      )
    }
  }
}

@Composable
internal fun RecoveryVerifyScreen(
  lock: PrivateSpaceLock,
  onBack: () -> Unit,
  onVerified: () -> Unit,
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val questions = remember { lock.recoveryQuestions() }
  val answers = remember {
    mutableStateListOf<String>().apply { repeat(questions.size) { add("") } }
  }
  var error by remember { mutableStateOf<String?>(null) }
  var busy by remember { mutableStateOf(false) }
  var lockoutRemaining by remember { mutableLongStateOf(lock.recoveryLockoutRemainingMs()) }

  LaunchedEffect(Unit) {
    while (true) {
      lockoutRemaining = lock.recoveryLockoutRemainingMs()
      delay(500)
    }
  }

  LaunchedEffect(lockoutRemaining > 0L) {
    if (lockoutRemaining <= 0L) error = null
  }

  fun submit() {
    if (busy || lockoutRemaining > 0L) return
    if (answers.size != questions.size || answers.any { it.isBlank() }) {
      error = context.getString(R.string.private_space_recovery_verify_incomplete)
      return
    }
    val submitted = answers.toList()
    busy = true
    scope.launch {
      when (val result = lock.verifyRecovery(submitted)) {
        is PinVerifyResult.Correct -> {
          busy = false
          onVerified()
        }
        is PinVerifyResult.Wrong -> {
          busy = false
          error = context.getString(R.string.private_space_recovery_wrong, result.remainingAttempts)
        }
        is PinVerifyResult.LockedOut -> {
          busy = false
          lockoutRemaining = result.remainingMs
        }
      }
    }
  }

  BackHandler { onBack() }

  CollapsibleHeaderScreen(
    title = stringResource(R.string.private_space_recovery_verify_title),
    showBackButton = true,
    onBackClick = onBack,
    containerColor = MaterialTheme.colorScheme.surfaceContainer,
  ) { contentModifier ->
    Column(
      modifier =
        contentModifier
          .fillMaxSize()
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 24.dp),
    ) {
      Spacer(Modifier.height(8.dp))
      Text(
        text = stringResource(R.string.private_space_recovery_verify_subtitle, questions.size),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Spacer(Modifier.height(16.dp))
      questions.forEachIndexed { index, question ->
        Surface(
          modifier = Modifier.fillMaxWidth(),
          shape = RoundedCornerShape(14.dp),
          color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
          Column(modifier = Modifier.padding(16.dp)) {
            Text(
              text = stringResource(R.string.private_space_recovery_question_n, index + 1),
              style = MaterialTheme.typography.labelLarge,
              color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(4.dp))
            Text(text = question, style = MaterialTheme.typography.titleMedium)
          }
        }
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
          value = answers.getOrElse(index) { "" },
          onValueChange = {
            if (index in answers.indices) answers[index] = it
            error = null
          },
          modifier = Modifier.fillMaxWidth(),
          label = { Text(stringResource(R.string.private_space_recovery_answer_label)) },
          singleLine = true,
          enabled = lockoutRemaining <= 0L && !busy,
        )
        Spacer(Modifier.height(16.dp))
      }
      Text(
        text =
          if (lockoutRemaining > 0L) {
            stringResource(
              R.string.private_space_recovery_locked,
              (lockoutRemaining / 1000L).coerceAtLeast(1L).toInt(),
            )
          } else {
            error ?: stringResource(R.string.private_space_recovery_answer_note)
          },
        style = MaterialTheme.typography.bodySmall,
        color =
          if (lockoutRemaining > 0L || error != null) {
            MaterialTheme.colorScheme.error
          } else {
            MaterialTheme.colorScheme.outline
          },
        minLines = 1,
      )
      Spacer(Modifier.height(16.dp))
      Button(
        onClick = { submit() },
        enabled = !busy && lockoutRemaining <= 0L,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Text(stringResource(R.string.private_space_recovery_verify_action))
      }
      Spacer(Modifier.height(8.dp))
      Text(
        text = stringResource(R.string.private_space_recovery_forgot_hint),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.outline,
      )
      Spacer(Modifier.height(32.dp))
    }
  }
}

private tailrec fun Context.findFragmentActivity(): FragmentActivity? =
  when (this) {
    is FragmentActivity -> this
    is ContextWrapper -> baseContext.findFragmentActivity()
    else -> null
  }
