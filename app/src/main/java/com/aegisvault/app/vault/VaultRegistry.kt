package com.aegisvault.app.vault

import com.aegisvault.app.crypto.BiometricKeyDeleter
import com.aegisvault.app.crypto.BiometricKeyManager
import com.aegisvault.app.crypto.CryptoEngine
import com.aegisvault.app.crypto.DefaultCryptoEngine
import com.aegisvault.app.crypto.FortressKeyProvider
import com.aegisvault.app.crypto.AndroidFortressKeyProvider
import com.aegisvault.app.crypto.SecurityMode
import java.io.File
import java.security.MessageDigest

enum class VaultSlot(val dirName: String) {
  SLOT_1(VaultConstants.VAULT_DIR_NAME),
  SLOT_2(VaultConstants.VAULT_DIR_NAME_2),
  ;

  companion object {
    fun fromDirName(dirName: String): VaultSlot? = entries.firstOrNull { it.dirName == dirName }
  }
}

sealed interface VaultSlotInfo {
  val slot: VaultSlot

  data class Empty(override val slot: VaultSlot) : VaultSlotInfo

  data class Unfinished(override val slot: VaultSlot) : VaultSlotInfo

  data class Damaged(override val slot: VaultSlot) : VaultSlotInfo

  data class Valid(
    override val slot: VaultSlot,
    val securityMode: SecurityMode,
    val vaultId: ByteArray,
  ) : VaultSlotInfo {
    override fun equals(other: Any?): Boolean {
      if (this === other) return true
      if (other !is Valid) return false
      return slot == other.slot &&
        securityMode == other.securityMode &&
        MessageDigest.isEqual(vaultId, other.vaultId)
    }

    override fun hashCode(): Int {
      var result = slot.hashCode()
      result = 31 * result + securityMode.hashCode()
      result = 31 * result + vaultId.contentHashCode()
      return result
    }
  }
}

data class VaultRegistrySnapshot(
  val isLoaded: Boolean = false,
  val slots: List<VaultSlotInfo> = emptyList(),
) {
  val existingVaults: List<VaultSlotInfo>
    get() = slots.filter { it is VaultSlotInfo.Valid || it is VaultSlotInfo.Damaged }

  val validVaults: List<VaultSlotInfo.Valid>
    get() = slots.filterIsInstance<VaultSlotInfo.Valid>()

  val unfinishedSlots: List<VaultSlotInfo.Unfinished>
    get() = slots.filterIsInstance<VaultSlotInfo.Unfinished>()

  val freeSlot: VaultSlot?
    get() = slots.firstOrNull { it is VaultSlotInfo.Empty }?.slot

  val existingSecurityModes: Set<SecurityMode>
    get() = validVaults.map { it.securityMode }.toSet()

  val missingSecurityMode: SecurityMode?
    get() {
      val modes = existingSecurityModes
      return when {
        modes.isEmpty() -> null
        SecurityMode.STANDARD !in modes -> SecurityMode.STANDARD
        SecurityMode.HARDWARE_BOUND !in modes -> SecurityMode.HARDWARE_BOUND
        else -> null
      }
    }

  val canAddAnotherVault: Boolean
    get() = freeSlot != null && existingSecurityModes.size < 2

  fun allowedModesForNewVault(): List<SecurityMode> {
    if (freeSlot == null) return emptyList()
    val modes = existingSecurityModes
    val result = mutableListOf<SecurityMode>()
    if (SecurityMode.STANDARD !in modes) result.add(SecurityMode.STANDARD)
    if (SecurityMode.HARDWARE_BOUND !in modes) result.add(SecurityMode.HARDWARE_BOUND)
    return result
  }

  fun infoFor(slot: VaultSlot): VaultSlotInfo? = slots.firstOrNull { it.slot == slot }

  fun hasStandardVault(): Boolean = SecurityMode.STANDARD in existingSecurityModes

  fun hasFortressVault(): Boolean = SecurityMode.HARDWARE_BOUND in existingSecurityModes
}

/**
 * Constraint hook checked under [VaultRegistry.registryLock] so duplicate vault types or vault IDs
 * cannot be written across folders even under concurrent calls.
 */
interface VaultRegistryConstraint {
  fun checkCanCreateMode(
    targetDir: File,
    mode: SecurityMode,
    vaultId: ByteArray?,
  ): VaultError?
}

/**
 * Owns one [VaultRepository] for each fixed vault folder (`filesDir/vault` and `filesDir/vault2`).
 *
 * Security invariants:
 * - Never moves, renames, or rewrites an existing vault folder.
 * - Never stores vault lists, names, or last-used vault in SharedPreferences; always reads headers
 *   directly from disk.
 * - Vault type always comes from `SecurityMode` in the vault header, never from the folder name.
 * - A folder with a damaged header or non-empty unexpected contents is never treated as free.
 * - All cross-slot create/restore checks and commits serialize through [registryLock].
 */
class VaultRegistry(
  val filesDir: File,
  private val engine: CryptoEngine = DefaultCryptoEngine(),
  private val biometricKeyDeleter: BiometricKeyDeleter = BiometricKeyManager,
  private val fortressKeyProvider: FortressKeyProvider = AndroidFortressKeyProvider,
  private val wallClockMs: () -> Long = { System.currentTimeMillis() },
) {
  internal val registryLock = Any()

  private val constraint = object : VaultRegistryConstraint {
    override fun checkCanCreateMode(
      targetDir: File,
      mode: SecurityMode,
      vaultId: ByteArray?,
    ): VaultError? {
      if (mode != SecurityMode.STANDARD && mode != SecurityMode.HARDWARE_BOUND) {
        return VaultError.CORRUPTED_OR_INVALID_VAULT
      }
      val normalizedTarget = targetDir.canonicalFileOrAbsolute()
      for (slot in VaultSlot.entries) {
        val repo = repositoryFor(slot)
        if (repo.vaultDirForBackup().canonicalFileOrAbsolute() == normalizedTarget) {
          continue
        }
        val info = inspectSlotLocked(slot, repo)
        if (info is VaultSlotInfo.Valid) {
          if (vaultId != null && MessageDigest.isEqual(info.vaultId, vaultId)) {
            return VaultError.VAULT_ALREADY_EXISTS
          }
          if (info.securityMode == mode) {
            return VaultError.VAULT_TYPE_ALREADY_EXISTS
          }
        }
      }
      return null
    }
  }

  private val repositories: Map<VaultSlot, VaultRepository> = VaultSlot.entries.associateWith { slot ->
    VaultRepository(
      vaultDir = File(filesDir, slot.dirName),
      engine = engine,
      biometricKeyDeleter = biometricKeyDeleter,
      fortressKeyProvider = fortressKeyProvider,
      wallClockMs = wallClockMs,
      slotLock = registryLock,
      registryConstraint = constraint,
      slotId = slot.dirName,
    )
  }

  fun repositoryFor(slot: VaultSlot): VaultRepository = repositories.getValue(slot)

  fun repositoryForDir(dir: File): VaultRepository? {
    val normalized = dir.canonicalFileOrAbsolute()
    return repositories.values.firstOrNull { it.vaultDirForBackup().canonicalFileOrAbsolute() == normalized }
  }

  fun repositoryForVaultId(vaultId: ByteArray): VaultRepository? = synchronized(registryLock) {
    for (slot in VaultSlot.entries) {
      val repo = repositoryFor(slot)
      val info = inspectSlotLocked(slot, repo)
      if (info is VaultSlotInfo.Valid && MessageDigest.isEqual(info.vaultId, vaultId)) {
        return@synchronized repo
      }
    }
    null
  }

  fun slotForVaultId(vaultId: ByteArray): VaultSlot? = synchronized(registryLock) {
    for (slot in VaultSlot.entries) {
      val repo = repositoryFor(slot)
      val info = inspectSlotLocked(slot, repo)
      if (info is VaultSlotInfo.Valid && MessageDigest.isEqual(info.vaultId, vaultId)) {
        return@synchronized slot
      }
    }
    null
  }

  fun allRepositories(): List<VaultRepository> = VaultSlot.entries.map { repositoryFor(it) }

  fun snapshot(): VaultRegistrySnapshot = synchronized(registryLock) {
    VaultRegistrySnapshot(
      isLoaded = true,
      slots = listSlotsLocked(),
    )
  }

  fun listSlots(): List<VaultSlotInfo> = synchronized(registryLock) {
    listSlotsLocked()
  }

  fun existingVaults(): List<VaultSlotInfo> = snapshot().existingVaults

  fun findFreeSlot(): VaultSlot? = synchronized(registryLock) {
    listSlotsLocked().firstOrNull { it is VaultSlotInfo.Empty }?.slot
  }

  fun findFreeRepository(): VaultRepository? = findFreeSlot()?.let { repositoryFor(it) }

  fun existingSecurityModes(): Set<SecurityMode> = snapshot().existingSecurityModes

  fun existingVaultIds(): List<ByteArray> = synchronized(registryLock) {
    listSlotsLocked()
      .filterIsInstance<VaultSlotInfo.Valid>()
      .map { it.vaultId.copyOf() }
  }

  fun hasVaultWithId(vaultId: ByteArray, excludingDir: File? = null): Boolean = synchronized(registryLock) {
    hasVaultWithIdLocked(vaultId, excludingDir)
  }

  internal fun hasVaultWithIdLocked(vaultId: ByteArray, excludingDir: File? = null): Boolean {
    val normalizedExcluded = excludingDir?.canonicalFileOrAbsolute()
    for (slot in VaultSlot.entries) {
      val repo = repositoryFor(slot)
      if (normalizedExcluded != null && repo.vaultDirForBackup().canonicalFileOrAbsolute() == normalizedExcluded) {
        continue
      }
      val info = inspectSlotLocked(slot, repo)
      if (info is VaultSlotInfo.Valid && MessageDigest.isEqual(info.vaultId, vaultId)) {
        return true
      }
    }
    return false
  }

  internal fun hasVaultWithModeLocked(mode: SecurityMode, excludingDir: File? = null): Boolean {
    val normalizedExcluded = excludingDir?.canonicalFileOrAbsolute()
    for (slot in VaultSlot.entries) {
      val repo = repositoryFor(slot)
      if (normalizedExcluded != null && repo.vaultDirForBackup().canonicalFileOrAbsolute() == normalizedExcluded) {
        continue
      }
      val info = inspectSlotLocked(slot, repo)
      if (info is VaultSlotInfo.Valid && info.securityMode == mode) {
        return true
      }
    }
    return false
  }

  internal fun checkCanCreateModeLocked(
    targetDir: File,
    mode: SecurityMode,
    vaultId: ByteArray?,
  ): VaultError? = constraint.checkCanCreateMode(targetDir, mode, vaultId)

  private fun listSlotsLocked(): List<VaultSlotInfo> =
    VaultSlot.entries.map { slot -> inspectSlotLocked(slot, repositoryFor(slot)) }

  private fun inspectSlotLocked(slot: VaultSlot, repo: VaultRepository): VaultSlotInfo {
    val dir = repo.vaultDirForBackup()
    if (dir.exists() && !dir.isDirectory) {
      return VaultSlotInfo.Damaged(slot)
    }
    val headerFile = repo.headerFileForTest()
    if (headerFile.exists() || repo.vaultExists()) {
      if (headerFile.exists() && !headerFile.isFile) return VaultSlotInfo.Damaged(slot)
      return when (val headerRes = repo.readHeaderForInspection()) {
        is VaultOperationResult.Success -> {
          val header = headerRes.value
          try {
            val mode = header.securityMode
            if (mode == SecurityMode.STANDARD || mode == SecurityMode.HARDWARE_BOUND) {
              VaultSlotInfo.Valid(
                slot = slot,
                securityMode = mode,
                vaultId = header.vaultId.copyOf(),
              )
            } else {
              VaultSlotInfo.Damaged(slot)
            }
          } finally {
            header.argon2Parameters.wipeSalt()
          }
        }
        is VaultOperationResult.Failure -> VaultSlotInfo.Damaged(slot)
      }
    }

    if (repo.hasUnfinishedSetupArtifacts()) {
      return VaultSlotInfo.Unfinished(slot)
    }
    if (repo.hasExistingVaultArtifacts()) {
      return VaultSlotInfo.Damaged(slot)
    }
    if (dir.exists() && dir.isDirectory) {
      val children = dir.listFiles() ?: return VaultSlotInfo.Damaged(slot)
      if (children.isNotEmpty()) {
        // Keep unknown non-empty directory contents untouched and never treat them as free.
        return VaultSlotInfo.Damaged(slot)
      }
    }
    return VaultSlotInfo.Empty(slot)
  }

  private fun File.canonicalFileOrAbsolute(): File =
    try {
      canonicalFile
    } catch (_: Exception) {
      absoluteFile
    }
}
