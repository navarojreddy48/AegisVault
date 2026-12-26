import re
class F:
    def __init__(s,p): s.p=p; s.t=open(p,encoding='utf8').read()
    def r(s,a,b,n=1):
        assert s.t.count(a)==n,(s.p,s.t.count(a),a[:90]); s.t=s.t.replace(a,b); return s
    def imp(s,*ns):
        for n in ns:
            if f'import {n}\n' not in s.t:
                i=s.t.index('import '); s.t=s.t[:i]+f'import {n}\n'+s.t[i:]
        ls=s.t.split('\n'); ix=[k for k,l in enumerate(ls) if l.startswith('import ')]
        im=sorted({ls[k] for k in ix}); ls=[l for l in ls if not l.startswith('import ')]
        ls[ix[0]:ix[0]]=im; s.t='\n'.join(ls); return s
    def save(s): open(s.p,'w',encoding='utf8',newline='\n').write(s.t)

# 1+2: the grant ends itself
f=F('share/ShareGrantStore.kt')
f.r('''    val deadlineElapsedMs: Long,
    val uriString: String?,
  )
''','''    val deadlineElapsedMs: Long,
    val uriString: String?,
    val appContext: Context?,
  ) {
    /** Ends this grant only, so an old timer or receiver can never end a newer one. */
    val expiryTimer = Runnable { endIfCurrent(this) }
    val screenOffReceiver = object : BroadcastReceiver() {
      override fun onReceive(context: Context?, intent: Intent?) {
        if (intent?.action == Intent.ACTION_SCREEN_OFF) endIfCurrent(this@ActiveGrant)
      }
    }

    fun wipe() {
      MemoryWipe.zero(bytes)
      MemoryWipe.zero(tokenBytes)
    }
  }
''')
f.r('  private val lock = Any()\n','''  private val lock = Any()
  private val mainHandler = Handler(Looper.getMainLooper())
''')
f.r('''    val uriToRevoke: String?
    val created: CreatedShareGrant
    try {''','''    val replaced: ActiveGrant?
    val grant: ActiveGrant
    val created: CreatedShareGrant
    try {''')
a=f.t.index('      synchronized(lock) {\n        val now = clockMs()'); b=f.t.index('    } finally {\n      if (!installed)')
f.t=f.t[:a]+'''      val deadline = clockMs() + GRANT_TTL_MS
      grant = ActiveGrant(
        tokenBytes = tokenAscii,
        bytes = plaintextBytes,
        displayName = safeName,
        mimeType = safeMime,
        deadlineElapsedMs = deadline,
        uriString = shareUri?.toString(),
        appContext = context?.applicationContext,
      )
      created = CreatedShareGrant(
        token = token,
        displayName = safeName,
        mimeType = safeMime,
        sizeBytes = plaintextBytes.size.toLong(),
        deadlineElapsedMs = deadline,
        uri = shareUri,
      )
      // Registered first, so there is no moment when a live grant could miss the screen going off.
      registerScreenOff(grant)
      synchronized(lock) {
        replaced = activeGrant
        replaced?.wipe()
        activeGrant = grant
        installed = true
        _isGrantActive.value = true
        // Android may delay this while the app is frozen, so every read also checks the deadline.
        mainHandler.postDelayed(grant.expiryTimer, GRANT_TTL_MS)
      }
'''+f.t[b:]
f.r('''    revokeUriQuietly(context, uriToRevoke)
    return created
''','''    finishEnded(replaced, context)
    return created
''')
f.r('    val uriToRevoke: String?\n','    val expired: ActiveGrant?\n',4)
f.r('uriToRevoke = expireIfNeededLocked(clockMs())','expired = expireIfNeededLocked(clockMs())',3)
f.r('''    if (uriToRevoke != null) {
      revokeUriQuietly(context, uriToRevoke)
      return true
    }
    return false
''','''    finishEnded(expired, context)
    return expired != null
''')
f.r('''    val expired: ActiveGrant?
    val hadGrant: Boolean
    synchronized(lock) {
      val old = activeGrant
      hadGrant = old != null
      uriToRevoke = old?.uriString
      if (old != null) {
        MemoryWipe.zero(old.bytes)
        MemoryWipe.zero(old.tokenBytes)
        activeGrant = null
      }
      _isGrantActive.value = false
    }
    revokeUriQuietly(context, uriToRevoke)
    return hadGrant
  }
''','''    val ended: ActiveGrant?
    synchronized(lock) {
      ended = activeGrant
      ended?.wipe()
      activeGrant = null
      _isGrantActive.value = false
    }
    finishEnded(ended, context)
    return ended != null
  }

  private fun endIfCurrent(grant: ActiveGrant) {
    synchronized(lock) {
      if (activeGrant !== grant) return
      grant.wipe()
      activeGrant = null
      _isGrantActive.value = false
    }
    finishEnded(grant, null)
  }

  private fun registerScreenOff(grant: ActiveGrant) {
    val context = grant.appContext ?: return
    val filter = IntentFilter(Intent.ACTION_SCREEN_OFF)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      context.registerReceiver(grant.screenOffReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
    } else {
      @Suppress("UnspecifiedRegisterReceiverFlag")
      context.registerReceiver(grant.screenOffReceiver, filter)
    }
  }

  /** Stops the timer and receiver of a grant that is already wiped, and revokes its link. */
  private fun finishEnded(grant: ActiveGrant?, context: Context?) {
    if (grant == null) return
    mainHandler.removeCallbacks(grant.expiryTimer)
    try {
      grant.appContext?.unregisterReceiver(grant.screenOffReceiver)
    } catch (_: IllegalArgumentException) {
      // Already unregistered.
    }
    revokeUriQuietly(context ?: grant.appContext, grant.uriString)
  }
''')
f.r('    revokeUriQuietly(context, uriToRevoke)\n','    finishEnded(expired, context)\n',2)
f.r('private fun expireIfNeededLocked(nowMs: Long): String? {','private fun expireIfNeededLocked(nowMs: Long): ActiveGrant? {')
f.r('''    val uri = grant.uriString
    MemoryWipe.zero(grant.bytes)
    MemoryWipe.zero(grant.tokenBytes)
    activeGrant = null
    _isGrantActive.value = false
    return uri
''','''    grant.wipe()
    activeGrant = null
    _isGrantActive.value = false
    return grant
''')
f.r(' * - [isGrantActive] exposes',''' * - Each grant ends itself: a timer at its deadline, and its own screen-off receiver registered
 *   with the application context, so neither depends on an open activity.
 * - [isGrantActive] exposes''')
f.imp('android.content.BroadcastReceiver','android.content.IntentFilter','android.os.Build','android.os.Handler','android.os.Looper').save()

# 5: say why a passphrase check failed
f=F('vault/VaultRepository.kt')
f.r('''  suspend fun verifyPassphraseAsync(passphrase: CharArray): Boolean = withContext(Dispatchers.Default) {
    verifyPassphrase(passphrase)
  }

  fun verifyPassphrase(passphrase: CharArray): Boolean {
''','''  suspend fun verifyPassphraseAsync(passphrase: CharArray): Boolean = withContext(Dispatchers.Default) {
    verifyPassphrase(passphrase)
  }

  suspend fun checkPassphraseAsync(passphrase: CharArray): VaultError? = withContext(Dispatchers.Default) {
    checkPassphrase(passphrase)
  }

  fun verifyPassphrase(passphrase: CharArray): Boolean = checkPassphrase(passphrase) == null

  /**
   * Returns null if [passphrase] opens this vault. Only [VaultError.UNLOCK_FAILED] means it is
   * wrong. Other errors, such as a hardware key problem, say nothing about the passphrase.
   */
  fun checkPassphrase(passphrase: CharArray): VaultError? {
''')
i=f.t.index('fun checkPassphrase(passphrase: CharArray): VaultError? {'); h=f.t[:i]; t=f.t[i:]
t=t.replace('is VaultOperationResult.Failure -> return false','is VaultOperationResult.Failure -> return res.error',1).replace('          true\n        }\n        is VaultOperationResult.Failure -> false','          null\n        }\n        is VaultOperationResult.Failure -> openRes.error',1)
f.t=h+t; f.save()

open('ui/model/PassphraseCheckMessages.kt','w',encoding='utf8',newline='\n').write('''package com.aegisvault.app.ui.model

import androidx.annotation.StringRes
import com.aegisvault.app.R
import com.aegisvault.app.vault.VaultError

/** Text for a failed passphrase check. Only a wrong passphrase uses [wrongPassphraseRes]. */
@StringRes
fun passphraseCheckErrorRes(error: VaultError, @StringRes wrongPassphraseRes: Int): Int = when (error) {
  VaultError.UNLOCK_FAILED -> wrongPassphraseRes
  VaultError.HARDWARE_KEY_UNAVAILABLE -> R.string.unlock_error_hardware_key_missing
  VaultError.HARDWARE_KEY_TEMPORARY_ERROR -> R.string.unlock_error_hardware_key_temporary
  VaultError.HARDWARE_KEY_MISMATCH -> R.string.unlock_error_hardware_key_mismatch
  else -> R.string.passphrase_check_unavailable
}
''')
M='com.aegisvault.app.ui.model.passphraseCheckErrorRes'
for p in ('ui/viewmodel/ItemViewerViewModel.kt','ui/viewmodel/NoteEditorViewModel.kt'):
    f=F(p); f.r('val ok = repository.verifyPassphraseAsync(chars)\n        if (ok) {','val error = repository.checkPassphraseAsync(chars)\n        if (error == null) {')
    f.r('errorRes = R.string.export_reauth_error,','errorRes = passphraseCheckErrorRes(error, R.string.export_reauth_error),')
    f.imp(M)
    if 'Note' in p:
        g='''    val repo = repository ?: activeSaveRepo
    val sess = session ?: activeSaveSession
    // Pause autosave'''
        f.r(g,'    if (askAboutEmptiedNote()) return\n'+g)
        g='''    val repo = repository ?: activeSaveRepo
    val sess = session ?: activeSaveSession
    exportPausedAutosave = true'''
        f.r(g,'    if (askAboutEmptiedNote()) return\n'+g)
        f.r('''  fun requestExport(
''','''  /**
   * If all text of a saved note was deleted but not saved, exporting or sharing would silently send
   * the old text. Asks what to do with the note instead. Returns true if it asked.
   */
  private fun askAboutEmptiedNote(): Boolean {
    val state = _uiState.value
    if (!state.isExistingNote || state.hasContent || !state.isDirty) return false
    cancelAutosaveTimers()
    _uiState.update { it.copy(showEmptyExistingNoteDialog = true, emptyExistingNoteFromSave = true) }
    return true
  }

  fun requestExport(
''')
    f.save()

f=F('ui/viewmodel/OrganizerViewModel.kt')
f.r('val ok = binding.repository.verifyPassphraseAsync(chars)','val error = binding.repository.checkPassphraseAsync(chars)')
f.r('''        if (ok) {
          exportAuthorizedIds''','''        if (error == null) {
          exportAuthorizedIds''')
f.r('''          tracker.recordFailure()
          _uiState.update { it.copy(isBusy = false, inputErrorRes = R.string.passphrase_check_error) }''','''          if (error == VaultError.UNLOCK_FAILED) tracker.recordFailure()
          _uiState.update {
            it.copy(isBusy = false, inputErrorRes = passphraseCheckErrorRes(error, R.string.passphrase_check_error))
          }''')
f.r('''        exportFileName(item),''','''        item.metadata.fileNameWithExtension(),''')
a=f.t.index('\n    fun exportFileName('); b=f.t.index('    }\n',a)+6; f.t=f.t[:a]+f.t[b:]
f.imp(M,'com.aegisvault.app.vault.fileNameWithExtension').save()

f=F('vault/VaultItemExtras.kt')
f.t+='''
/** Notes have no file extension in the vault, but other apps need one to open them. */
fun VaultItemMetadata.fileNameWithExtension(): String =
  if (type == VaultItemType.NOTE && !name.endsWith(".txt", ignoreCase = true)) "$name.txt" else name
'''
f.save()

f=F('ui/viewmodel/ShareFlowViewModel.kt')
f.r('val ok = repo.verifyPassphraseAsync(chars)','val error = repo.checkPassphraseAsync(chars)').r('        if (ok) {\n','        if (error == null) {\n')
f.r('          tracker.recordFailure()\n','          if (error == VaultError.UNLOCK_FAILED) tracker.recordFailure()\n')
f.r('errorRes = R.string.share_reauth_error,','errorRes = passphraseCheckErrorRes(error, R.string.share_reauth_error),')
f.r('    val decRes = repository.readDecryptedItemBytesAsync(session, item)\n','''    val decRes = try {
      repository.readDecryptedItemBytesAsync(session, item)
    } catch (_: OutOfMemoryError) {
      null
    }
''')
f.r('''    when (decRes) {
      is VaultOperationResult.Failure -> {''','''    when (decRes) {
      null, is VaultOperationResult.Failure -> {''')
f.r('statusMessageRes = R.string.share_error_damaged,','statusMessageRes = if (decRes == null) R.string.share_error_memory else R.string.share_error_damaged,')
f.r('rawName = item.name,','rawName = item.fileNameWithExtension(),')
f.imp(M,'com.aegisvault.app.vault.VaultError','com.aegisvault.app.vault.fileNameWithExtension').save()

f=F('../../../../res/values/strings.xml')
f.r('    <string name="share_error_damaged">','    <string name="share_error_memory">Your phone doesn\\\'t have enough free memory to share this item. Close other apps and try again. Nothing was shared.</string>\n    <string name="share_error_damaged">'.replace("\\\\'","\\'"))
f.r('    <string name="passphrase_check_error">','    <string name="passphrase_check_unavailable">The vault could not be checked, so nothing was sent. Lock the vault and try again.</string>\n    <string name="passphrase_check_error">')
f.r('<string name="note_empty_delete">Delete note</string>','<string name="note_empty_delete">Move note to Trash</string>').save()
f=F('../../../../../../build.gradle.kts'); f.r('versionCode = 2','versionCode = 3').r('versionName = "1.1"','versionName = "1.1.1"').save()
