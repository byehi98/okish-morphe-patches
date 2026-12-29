package app.swiftbackup.patches.encryption

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.AccessFlags

/**
 * om.a(fc3, jl0, ol): main app backup worker that creates Data (.dat), ExtData (.extdat), and
 * Media (.med) SBA archives and updates LocalMetadata encryption fields.
 * Pinned to 5.1.1 by COMPATIBILITY_SWIFTBACKUP.
 */
object AppBackupTaskExecuteFingerprint : Fingerprint(
    definingClass = "Lom;",
    name = "a",
    parameters = listOf("Lfc3;", "Ljl0;", "Lol;"),
    returnType = "V",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    filters = listOf(
        string("Creating Data backup")
    )
)

/**
 * om.h(ol): builds the BackupPlan (ll0) carrying the current password hash so incremental checks
 * can compare against stored metadata.
 * Pinned to 5.1.1 by COMPATIBILITY_SWIFTBACKUP.
 */
object AppBackupTaskPlanFingerprint : Fingerprint(
    definingClass = "Lom;",
    name = "h",
    parameters = listOf("Lol;"),
    returnType = "Lmm;",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    filters = listOf(
        string("MultipleBackupStrategy: ")
    )
)

/**
 * SbaAppDataRootRequestBuilder.a(cj, boolean, boolean, ls1): serialises _meta.json inside app
 * data (.dat) SBA archives, where encrypted is hardcoded to true.
 */
object SbaAppDataMetadataFingerprint : Fingerprint(
    definingClass = "Lorg/swiftapps/swiftbackup/apptasks/sba/a;",
    name = "a",
    parameters = listOf("Lcj;", "Z", "Z", "Lls1;"),
    returnType = "Ljava/lang/String;",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC)
)

/**
 * y31.b(): CallsTask backup worker that derives the call logs encryption password (r66.g) and
 * writes the .cls SBA archive via t97.e.
 * Pinned to 5.1.1 by COMPATIBILITY_SWIFTBACKUP.
 */
object CallsBackupTaskFingerprint : Fingerprint(
    definingClass = "Ly31;",
    name = "b",
    parameters = listOf(),
    returnType = "V",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    filters = listOf(
        string("swiftbackup.calls.v3")
    )
)

/**
 * gn5.b(): MessagesTask backup worker that derives the messages encryption password (r66.h) and
 * writes the .msg SBA archive via t97.e.
 * Pinned to 5.1.1 by COMPATIBILITY_SWIFTBACKUP.
 */
object MessagesBackupTaskFingerprint : Fingerprint(
    definingClass = "Lgn5;",
    name = "b",
    parameters = listOf(),
    returnType = "V",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    filters = listOf(
        string("swiftbackup.messages.v3")
    )
)

/**
 * wp3.f(...): folder archive creator that pulls FolderBackup.i (lp3.i) password chars and forwards
 * them to up3 / SbaHelper.
 * Pinned to 5.1.1 by COMPATIBILITY_SWIFTBACKUP.
 */
object FolderArchiveCreatorFingerprint : Fingerprint(
    definingClass = "Lwp3;",
    name = "f",
    parameters = listOf("Lfc3;", "Lfc3;", "Ljava/util/ArrayList;", "J", "J", "Lls1;", "Lsz3;"),
    returnType = "V",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    filters = listOf(
        string("createFolderArchive")
    )
)

/**
 * zc6.j(int): PreferenceFragmentCompat.setPreferencesFromResource — every settings screen
 * inflates through here, so the unencrypted patch can hide the declarative "Encrypt…" rows
 * (apps/messages/calls/folders_encryption_on, referenced by no code) right after inflation.
 * Pinned to 5.1.1 by COMPATIBILITY_SWIFTBACKUP.
 */
object SetPreferencesFromResourceFingerprint : Fingerprint(
    definingClass = "Lzc6;",
    name = "j",
    parameters = listOf("I"),
    returnType = "V",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    filters = listOf(
        string("This should be called after super.onCreate.")
    )
)

/**
 * n84.a(fc3, Class): GsonHelper.fromEncryptedFile — decrypts (b72) then Gson-parses.
 * Wifi reads (c49 merge, m61 local list, sm4 cloud download) all call it with o49.class;
 * other entities pass their own class, so gating on o49 keeps the wifi plaintext read
 * scoped to wifi only.
 * Pinned to 5.1.1 by COMPATIBILITY_SWIFTBACKUP.
 */
object EncryptedEntityReadFingerprint : Fingerprint(
    definingClass = "Ln84;",
    name = "a",
    parameters = listOf("Lfc3;", "Ljava/lang/Class;"),
    returnType = "Ljava/lang/Object;",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    filters = listOf(
        string("fromEncryptedFile: File not found at ")
    )
)

/**
 * n84.g(Object, fc3): GsonHelper encrypt-JSON-to-file. Wifi backup (c49.b) calls it with
 * an o49; calls backup (y31) calls it with an x11, so gating on o49 keeps the wifi
 * plaintext write scoped to wifi only.
 * Pinned to 5.1.1 by COMPATIBILITY_SWIFTBACKUP.
 */
object EncryptedEntityWriteFingerprint : Fingerprint(
    definingClass = "Ln84;",
    name = "g",
    parameters = listOf("Ljava/lang/Object;", "Lfc3;"),
    returnType = "Z",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    filters = listOf(
        string("encryptJsonString: ")
    )
)
