package com.aegisvault.app.login

import com.aegisvault.app.vault.VaultItemMetadata
import com.aegisvault.app.vault.VaultItemType

/**
 * A saved login. It is stored as an encrypted note with its own MIME type and readable text, so the
 * item list format is unchanged and older versions show it as an ordinary note.
 */
data class LoginEntry(
  val username: String = "",
  val password: String = "",
  val website: String = "",
  val totp: TotpConfig? = null,
  val notes: String = "",
) {
  override fun toString(): String = "LoginEntry(hidden)"

  fun toText(): String = buildString {
    append(FIRST_LINE).append('\n')
    append(USERNAME).append(oneLine(username)).append('\n')
    append(PASSWORD).append(oneLine(password)).append('\n')
    append(WEBSITE).append(oneLine(website)).append('\n')
    append(CODE_KEY).append(totp?.let(Totp::format).orEmpty()).append('\n')
    append(NOTES).append('\n')
    append(notes)
  }

  companion object {
    const val MIME_TYPE = "application/vnd.aegisvault.login"
    private const val FIRST_LINE = "AegisVault login"
    private const val USERNAME = "Username: "
    private const val PASSWORD = "Password: "
    private const val WEBSITE = "Website: "
    private const val CODE_KEY = "Login code key: "
    private const val NOTES = "Notes:"

    private fun oneLine(value: String) = value.replace("\r", "").replace("\n", "")

    /** Null if the text isn't exactly in the stored form, so nothing is dropped silently. */
    fun fromText(text: String): LoginEntry? {
      val lines = text.split("\n", limit = 7)
      if (lines.size != 7 || lines[0] != FIRST_LINE || lines[5] != NOTES) return null
      fun field(index: Int, label: String): String? =
        lines[index].takeIf { it.startsWith(label) }?.substring(label.length)
      val codeKey = field(4, CODE_KEY) ?: return null
      return LoginEntry(
        username = field(1, USERNAME) ?: return null,
        password = field(2, PASSWORD) ?: return null,
        website = field(3, WEBSITE) ?: return null,
        totp = if (codeKey.isEmpty()) null else Totp.parse(codeKey) ?: return null,
        notes = lines[6],
      )
    }
  }
}

val VaultItemMetadata.isLogin: Boolean
  get() = type == VaultItemType.NOTE && mimeType == LoginEntry.MIME_TYPE
