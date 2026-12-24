package com.aegisvault.app.crypto.selftest

import com.aegisvault.app.crypto.AdPurpose
import com.aegisvault.app.crypto.AssociatedDataBuilder
import com.aegisvault.app.crypto.AssociatedDataContext
import com.aegisvault.app.crypto.CryptoConstants
import com.aegisvault.app.crypto.CryptoEngine
import com.aegisvault.app.crypto.CryptoResult
import com.aegisvault.app.crypto.MemoryWipe
import com.aegisvault.app.crypto.Sha256Hasher
import com.aegisvault.app.vault.BackupHeader
import com.aegisvault.app.vault.BackupResult
import com.aegisvault.app.vault.VaultBackupManager
import com.aegisvault.app.vault.VaultConstants
import com.aegisvault.app.vault.VaultOperationResult
import com.aegisvault.app.vault.VaultRepository
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.file.Files

internal object BackupSelfTestChecks {
  fun runAll(
    engine: CryptoEngine,
    sourceRepo: VaultRepository,
    sourcePassphrase: CharArray,
    recoveryCode: CharArray,
  ): List<SelfTestCheckResult> {
    val rootDir = Files.createTempDirectory("aegis-selftest-backup").toFile()
    val backupManager = VaultBackupManager(engine)
    val restoredPassphrase = "maple timber orchard quartz".toCharArray()
    val wrongRecovery = recoveryCode.copyOf().also {
      it[0] = if (it[0] == 'A') 'B' else 'A'
    }

    try {
      // Create a verified portable backup of the populated source vault.
      val backupOut = ByteArrayOutputStream()
      val headerBefore = (sourceRepo.readHeaderForInspection() as? VaultOperationResult.Success)?.value
        ?: return failedAll("Source vault header unavailable.")
      val session = (sourceRepo.unlockWithPassphrase(sourcePassphrase) as? VaultOperationResult.Success)?.value
        ?: return failedAll("Source vault unlock failed.")

      val originalItems: List<Pair<String, ByteArray>>
      val backupBytes: ByteArray
      val sourceObjectsDir = sourceRepo.objectsDirForTest()
      val firstItem = try {
        val index = (sourceRepo.loadIndex(session) as? VaultOperationResult.Success)?.value
          ?: error("Index load failed.")
        check(index.items.isNotEmpty()) { "Expected source vault to contain at least one item." }

        originalItems = index.items.map { item ->
          val plain = (sourceRepo.readDecryptedItemBytes(session, item) as? VaultOperationResult.Success)?.value
            ?: error("Could not decrypt source item.")
          item.objectFileName() to plain
        }

        val created = backupManager.createAndVerifyBackup(
          repository = sourceRepo,
          session = session,
          outputStreamProvider = { backupOut },
          verifyInputStreamProvider = { ByteArrayInputStream(backupOut.toByteArray()) },
          nowEpochMs = 1_760_000_000_000L,
        )
        check(created is BackupResult.Success) { "Backup creation or verification failed." }
        backupBytes = backupOut.toByteArray()
        index.items.first()
      } catch (t: Throwable) {
        session.lock()
        headerBefore.argon2Parameters.wipeSalt()
        return failedAll(t.message?.take(140) ?: "Failed to create test backup.")
      }

      val roundTrip = runCheck(SelfTestId.VAULT_BACKUP_RESTORE_ROUND_TRIP) {
        val parsedHeader = (BackupHeader.readFrom(ByteArrayInputStream(backupBytes)) as? CryptoResult.Success)?.value
          ?: error("Backup header could not be parsed.")
        val headerSize = parsedHeader.encode().size
        check(!containsBytes(backupBytes.copyOf(headerSize), CryptoConstants.ENVELOPE_MAGIC)) {
          "Backup header unexpectedly contains a passphrase envelope marker."
        }

        val targetVaultDir = File(rootDir, "restored-vault")
        val restoreRes = backupManager.restoreBackup(
          input = ByteArrayInputStream(backupBytes),
          recoveryCodeInput = recoveryCode,
          newPassphrase = restoredPassphrase,
          targetVaultDir = targetVaultDir,
        )
        check(restoreRes is BackupResult.Success) { "Backup restore failed." }
        check(restoreRes.value.itemCount == originalItems.size) { "Restored item count mismatch." }
        check(noStagingDirs(rootDir)) { "Staging directory remained after restore." }

        val restoredRepo = VaultRepository(targetVaultDir, engine)
        check(restoredRepo.unlockWithPassphrase(sourcePassphrase) is VaultOperationResult.Failure) {
          "Old passphrase unexpectedly unlocked restored vault."
        }
        val restoredSession = (restoredRepo.unlockWithPassphrase(restoredPassphrase) as? VaultOperationResult.Success)?.value
          ?: error("New passphrase failed to unlock restored vault.")
        try {
          val restoredIndex = (restoredRepo.loadIndex(restoredSession) as? VaultOperationResult.Success)?.value
            ?: error("Restored index could not be loaded.")
          check(restoredIndex.items.size == originalItems.size) { "Restored index item count mismatch." }
          for ((objId, expectedPlain) in originalItems) {
            val match = restoredIndex.items.firstOrNull { it.objectFileName() == objId }
              ?: error("Missing restored object.")
            val actualPlain = (restoredRepo.readDecryptedItemBytes(restoredSession, match) as? VaultOperationResult.Success)?.value
              ?: error("Failed to decrypt restored object.")
            try {
              check(actualPlain.contentEquals(expectedPlain)) { "Restored object plaintext mismatch." }
            } finally {
              MemoryWipe.zero(actualPlain)
            }
          }
        } finally {
          restoredSession.lock()
        }
        "Backup excluded passphrase envelope; restored vault unlocked with new passphrase and matched all objects."
      }

      val wrongRecoveryCheck = runCheck(SelfTestId.VAULT_BACKUP_WRONG_RECOVERY) {
        val inspectRes = backupManager.inspectBackup(ByteArrayInputStream(backupBytes), wrongRecovery)
        check(inspectRes is BackupResult.Failure) { "Wrong recovery code passed backup inspection." }
        val targetDir = File(rootDir, "wrong-recovery-vault")
        val restoreRes = backupManager.restoreBackup(
          input = ByteArrayInputStream(backupBytes),
          recoveryCodeInput = wrongRecovery,
          newPassphrase = restoredPassphrase,
          targetVaultDir = targetDir,
        )
        check(restoreRes is BackupResult.Failure) { "Wrong recovery code passed backup restore." }
        check(!targetDir.exists() && noStagingDirs(rootDir)) {
          "Failed restore created target vault or left staging folder."
        }
        "Wrong recovery code rejected on inspect and restore with no staging artifacts."
      }

      val modifiedCheck = runCheck(SelfTestId.VAULT_BACKUP_MODIFIED) {
        val headerSize = (BackupHeader.readFrom(ByteArrayInputStream(backupBytes)) as CryptoResult.Success).value.encode().size
        val manifestLen = readIntBe(backupBytes, headerSize)
        val manifestPayloadOffset = headerSize + 4
        val firstObjectOffset = manifestPayloadOffset + manifestLen

        val positions = listOf(
          "header" to (headerSize - 5),
          "manifest" to (manifestPayloadOffset + manifestLen / 2),
          "object ciphertext" to (firstObjectOffset + 16),
        )
        for ((label, pos) in positions) {
          val mutated = backupBytes.copyOf()
          mutated[pos] = (mutated[pos].toInt() xor 0x01).toByte()
          val verifyRes = backupManager.verifyBackupForTestRestore(
            input = ByteArrayInputStream(mutated),
            recoveryCodeInput = recoveryCode,
          )
          check(verifyRes is BackupResult.Failure) { "Modified $label passed test restore." }

          val targetDir = File(rootDir, "modified-vault-${label.replace(' ', '-')}")
          val restoreRes = backupManager.restoreBackup(
            input = ByteArrayInputStream(mutated),
            recoveryCodeInput = recoveryCode,
            newPassphrase = restoredPassphrase,
            targetVaultDir = targetDir,
          )
          check(restoreRes is BackupResult.Failure) { "Modified $label passed restore." }
          check(!targetDir.exists() && noStagingDirs(rootDir)) {
            "Modified $label restore left target or staging folder."
          }
        }
        "1-byte flips in header, encrypted manifest, and object ciphertext all rejected."
      }

      val truncExtendCheck = runCheck(SelfTestId.VAULT_BACKUP_TRUNCATED_EXTENDED) {
        val truncated = backupBytes.copyOf(backupBytes.size - 1)
        val extended = backupBytes.copyOf(backupBytes.size + 1).also { it[it.lastIndex] = 0x5A }

        for ((label, data) in listOf("truncated" to truncated, "extended" to extended)) {
          val verifyRes = backupManager.verifyBackupForTestRestore(
            input = ByteArrayInputStream(data),
            recoveryCodeInput = recoveryCode,
          )
          check(verifyRes is BackupResult.Failure) { "$label backup passed test restore." }
          val targetDir = File(rootDir, "trunc-ext-$label")
          val restoreRes = backupManager.restoreBackup(
            input = ByteArrayInputStream(data),
            recoveryCodeInput = recoveryCode,
            newPassphrase = restoredPassphrase,
            targetVaultDir = targetDir,
          )
          check(restoreRes is BackupResult.Failure) { "$label backup passed restore." }
          check(!targetDir.exists() && noStagingDirs(rootDir)) {
            "$label restore left target or staging folder."
          }
        }
        "Truncated (-1 B) and extended (+1 B) backup files both rejected."
      }

      val duplicateIdCheck = runCheck(SelfTestId.VAULT_BACKUP_DUPLICATE_OBJECT_ID) {
        val crafted = craftDuplicateObjectIdBackup(
          engine = engine,
          session = session,
          vaultHeader = headerBefore,
          item = firstItem,
          objectFile = File(sourceObjectsDir, firstItem.objectFileName()),
        )
        val verifyRes = backupManager.verifyBackupForTestRestore(
          input = ByteArrayInputStream(crafted),
          recoveryCodeInput = recoveryCode,
        )
        check(verifyRes is BackupResult.Failure) { "Duplicate object ID backup passed test restore." }
        val targetDir = File(rootDir, "duplicate-id-vault")
        val restoreRes = backupManager.restoreBackup(
          input = ByteArrayInputStream(crafted),
          recoveryCodeInput = recoveryCode,
          newPassphrase = restoredPassphrase,
          targetVaultDir = targetDir,
        )
        check(restoreRes is BackupResult.Failure) { "Duplicate object ID backup passed restore." }
        check(!targetDir.exists() && noStagingDirs(rootDir)) {
          "Duplicate object ID restore left target or staging folder."
        }
        "Backup containing duplicate object ID rejected cleanly with no staging artifacts."
      }

      originalItems.forEach { (_, plain) -> MemoryWipe.zero(plain) }
      session.lock()
      headerBefore.argon2Parameters.wipeSalt()

      return listOf(
        roundTrip,
        wrongRecoveryCheck,
        modifiedCheck,
        truncExtendCheck,
        duplicateIdCheck,
      )
    } finally {
      MemoryWipe.zero(restoredPassphrase)
      MemoryWipe.zero(wrongRecovery)
      rootDir.deleteRecursively()
    }
  }

  private fun craftDuplicateObjectIdBackup(
    engine: CryptoEngine,
    session: com.aegisvault.app.vault.VaultSession,
    vaultHeader: com.aegisvault.app.vault.VaultHeader,
    item: com.aegisvault.app.vault.VaultItemMetadata,
    objectFile: File,
  ): ByteArray {
    val ciphertext = objectFile.readBytes()
    val sha256 = Sha256Hasher.hash(ciphertext)
    val backupHeader = BackupHeader(
      formatVersion = VaultConstants.FORMAT_VERSION,
      vaultId = vaultHeader.vaultId,
      securityMode = vaultHeader.securityMode,
      recoveryEnvelope = vaultHeader.recoveryEnvelope,
    ).encode()

    // Intentionally bypass BackupManifest.encode() to emit two entries with the same objectId.
    val rawManifestBaos = ByteArrayOutputStream()
    DataOutputStream(rawManifestBaos).use { out ->
      out.write(VaultConstants.BACKUP_MANIFEST_MAGIC)
      out.writeInt(VaultConstants.FORMAT_VERSION)
      out.writeLong(1_760_000_000_000L)
      out.writeLong(1L)
      out.writeInt(2)
      val nameBytes = item.name.toByteArray(Charsets.UTF_8)
      val mimeBytes = item.mimeType.toByteArray(Charsets.UTF_8)
      repeat(2) {
        out.writeInt(item.objectId.size)
        out.write(item.objectId)
        out.writeInt(item.wrappedDek.size)
        out.write(item.wrappedDek)
        out.writeInt(nameBytes.size)
        out.write(nameBytes)
        out.writeByte(item.type.wireValue.toInt())
        out.writeInt(mimeBytes.size)
        out.write(mimeBytes)
        out.writeLong(item.plaintextSizeBytes)
        out.writeLong(item.createdAtEpochMs)
        out.writeLong(item.updatedAtEpochMs)
        out.writeLong(item.ciphertextLengthBytes)
        out.writeInt(sha256.size)
        out.write(sha256)
      }
    }
    val manifestPlain = rawManifestBaos.toByteArray()
    val manifestAd = AssociatedDataBuilder.build(
      AssociatedDataContext(
        formatVersion = VaultConstants.FORMAT_VERSION,
        purpose = AdPurpose.BACKUP_MANIFEST,
        vaultId = vaultHeader.vaultId,
        securityMode = vaultHeader.securityMode,
      ),
    )
    val manifestCipher = try {
      session.useBackupManifestKey { key -> engine.encryptSmall(key, manifestPlain, manifestAd) }
    } finally {
      MemoryWipe.zero(manifestPlain)
    }

    val outBaos = ByteArrayOutputStream()
    DataOutputStream(outBaos).use { out ->
      out.write(backupHeader)
      out.writeInt(manifestCipher.size)
      out.write(manifestCipher)
      out.write(ciphertext)
      out.write(ciphertext)
    }
    return outBaos.toByteArray()
  }

  private fun runCheck(id: SelfTestId, block: () -> String): SelfTestCheckResult {
    return try {
      SelfTestCheckResult(id = id, passed = true, detail = block())
    } catch (t: Throwable) {
      SelfTestCheckResult(id = id, passed = false, detail = t.message?.take(140) ?: "Check failed.")
    }
  }

  private fun failedAll(reason: String): List<SelfTestCheckResult> = listOf(
    SelfTestId.VAULT_BACKUP_RESTORE_ROUND_TRIP,
    SelfTestId.VAULT_BACKUP_WRONG_RECOVERY,
    SelfTestId.VAULT_BACKUP_MODIFIED,
    SelfTestId.VAULT_BACKUP_TRUNCATED_EXTENDED,
    SelfTestId.VAULT_BACKUP_DUPLICATE_OBJECT_ID,
  ).map { SelfTestCheckResult(id = it, passed = false, detail = reason) }

  private fun noStagingDirs(parentDir: File): Boolean =
    parentDir.listFiles().orEmpty().none { it.name.startsWith(VaultConstants.BACKUP_STAGING_PREFIX) }

  private fun readIntBe(bytes: ByteArray, offset: Int): Int =
    ((bytes[offset].toInt() and 0xFF) shl 24) or
      ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
      ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
      (bytes[offset + 3].toInt() and 0xFF)

  private fun containsBytes(haystack: ByteArray, needle: ByteArray): Boolean {
    if (needle.isEmpty() || needle.size > haystack.size) return false
    outer@ for (i in 0..(haystack.size - needle.size)) {
      for (j in needle.indices) {
        if (haystack[i + j] != needle[j]) continue@outer
      }
      return true
    }
    return false
  }
}
