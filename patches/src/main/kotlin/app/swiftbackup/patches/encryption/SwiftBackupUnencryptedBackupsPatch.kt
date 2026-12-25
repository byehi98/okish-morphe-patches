package app.swiftbackup.patches.encryption

import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.util.getReference
import app.swiftbackup.patches.shared.Constants.COMPATIBILITY_SWIFTBACKUP
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

private const val SBA_PASSWORD_WRAPPER = "Lm97;"
private const val SBA_NO_ENCRYPTION = "Ln97;->f:Ln97;"
private const val LOCAL_METADATA = "Lorg/swiftapps/swiftbackup/model/app/LocalMetadata;"
private const val LAZY_DELEGATE = "Lk68;"
private const val PASSWORD_HELPER = "Lr66;"
private const val SBA_APP_DATA_META =
    "Lorg/swiftapps/swiftbackup/apptasks/sba/SbaAppDataRootRequestBuilder\$SbaAppDataArchiveMetadata;"
private const val FOLDER_BACKUP = "Llp3;"
private const val FOLDER_CREATOR = "Lwp3;"
private const val BACKUP_PLAN = "Lll0;"
private const val LONG_BOX = "Lxq6;"

/**
 * Lets Swift Backup write unencrypted SBA archives across App Data (.dat), External Data (.extdat),
 * Media (.med), Call Logs (.cls), Messages (.msg), and Folders (local and cloud), plus plaintext
 * wifi backups (wifi_networks.wfi JSON instead of the Conceal-encrypted container), while keeping
 * restore support intact for both plain and previously encrypted archives.
 */
@Suppress("unused")
val swiftBackupUnencryptedBackupsPatch = bytecodePatch(
    name = "Swift Backup Unencrypted Backups",
    description = "Writes unencrypted backups for app data, media, messages, call logs, folders (local and cloud), and wifi while keeping restore support for both encrypted and unencrypted archives.",
    default = false
) {
    compatibleWith(COMPATIBILITY_SWIFTBACKUP)

    execute {
        patchAppBackupExecution(AppBackupTaskExecuteFingerprint.method)
        patchAppBackupPlan(AppBackupTaskPlanFingerprint.method)
        patchSbaAppDataMetadata(SbaAppDataMetadataFingerprint.method)
        patchEmptyCharArrayCall(CallsBackupTaskFingerprint.method, "g", "calls")
        patchEmptyCharArrayCall(MessagesBackupTaskFingerprint.method, "h", "messages")
        patchFolderArchiveCreator(FolderArchiveCreatorFingerprint.method)
        patchWifiPlainWrite(EncryptedEntityWriteFingerprint.method)
        patchWifiPlainRead(EncryptedEntityReadFingerprint.method)
        patchSettingsEncryptionRows(SetPreferencesFromResourceFingerprint.method)
        println("SwiftBackup: enabled unencrypted backups for apps, calls, messages, folders, and wifi")
    }
}

private fun patchAppBackupExecution(method: MutableMethod) {
    val insns = method.instructions.toList()

    // 1. Replace all three AEGIS-256 password wrappers (new m97(...)) with n97.f (no encryption).
    val m97Ranges = mutableListOf<IntRange>()
    var replacedWrappers = 0
    for (i in insns.indices) {
        val ins = insns[i]
        if (ins.opcode != Opcode.NEW_INSTANCE) continue
        if (ins.getReference<TypeReference>()?.type != SBA_PASSWORD_WRAPPER) continue

        val initIdx = ((i + 1) until minOf(i + 12, insns.size)).firstOrNull { j ->
            insns[j].opcode == Opcode.INVOKE_DIRECT &&
                insns[j].getReference<MethodReference>()?.let {
                    it.definingClass == SBA_PASSWORD_WRAPPER && it.name == "<init>"
                } == true
        } ?: throw PatchException("Missing m97.<init> after new-instance at index $i")

        val destReg = (ins as OneRegisterInstruction).registerA
        method.replaceInstruction(i, "sget-object v$destReg, $SBA_NO_ENCRYPTION")
        for (k in (i + 1)..initIdx) {
            method.replaceInstruction(k, "nop")
        }
        m97Ranges.add(i..initIdx)
        replacedWrappers++
    }
    if (replacedWrappers != 3) {
        throw PatchException("Expected 3 m97 encryption wrappers in om.a, found $replacedWrappers")
    }

    // 2. Skip om.o password derivation before the Data block (Data calls Arrays.fill(v14) later, so
    // replace the pre-try Arrays.copyOf([CI)[C with an empty char[0] instead of null).
    var clearedDataCopy = 0
    for (i in 4 until insns.size - 1) {
        if (m97Ranges.any { i in it }) continue
        val ins = insns[i]
        if (ins.opcode != Opcode.INVOKE_STATIC) continue
        val ref = ins.getReference<MethodReference>() ?: continue
        if (ref.definingClass != "Ljava/util/Arrays;" || ref.name != "copyOf" ||
            ref.returnType != "[C"
        ) continue

        val getValIdx = i - 4
        val moveTmpIdx = i - 3
        val checkCastIdx = i - 2
        val lenIdx = i - 1
        val moveDestIdx = i + 1

        if (!insns[getValIdx].isLazyGetValue() ||
            insns[moveTmpIdx].opcode != Opcode.MOVE_RESULT_OBJECT ||
            insns[checkCastIdx].opcode != Opcode.CHECK_CAST ||
            insns[lenIdx].opcode != Opcode.ARRAY_LENGTH ||
            insns[moveDestIdx].opcode != Opcode.MOVE_RESULT_OBJECT
        ) {
            throw PatchException("Unexpected Data password copy sequence around index $i")
        }

        val tempReg = (insns[moveTmpIdx] as OneRegisterInstruction).registerA
        val destReg = (insns[moveDestIdx] as OneRegisterInstruction).registerA
        if (tempReg >= 16 || destReg >= 16) {
            throw PatchException("Data password copy registers exceed 4-bit limit: v$tempReg, v$destReg")
        }

        method.replaceInstruction(getValIdx, "const/4 v$tempReg, 0x0")
        method.replaceInstruction(moveTmpIdx, "new-array v$destReg, v$tempReg, [C")
        for (k in checkCastIdx..moveDestIdx) {
            method.replaceInstruction(k, "nop")
        }
        clearedDataCopy++
    }
    if (clearedDataCopy != 1) {
        throw PatchException("Expected 1 Data password copy sequence in om.a, found $clearedDataCopy")
    }

    // 3. Record unencrypted metadata in LocalMetadata.update(Data|ExtData|Media)Details so local,
    // cloud-synced metadata, UI labels, and incremental checks see (FALSE, null, null).
    val metadataMethods = setOf("updateDataDetails", "updateExtDataDetails", "updateMediaDetails")
    var updatedMetadataCalls = 0
    for (i in insns.indices) {
        val ins = insns[i]
        if (ins.opcode != Opcode.INVOKE_VIRTUAL_RANGE) continue
        val ref = ins.getReference<MethodReference>() ?: continue
        if (ref.definingClass != LOCAL_METADATA || ref.name !in metadataMethods) continue

        val startReg = (ins as RegisterRangeInstruction).startRegister
        val encryptedReg = startReg + 3
        val methodReg = startReg + 4
        val hashReg = startReg + 5
        val searchStart = (i - 20).coerceAtLeast(0)

        var patchedFlag = false
        var patchedMethod = false
        var patchedHash = false

        for (j in i - 1 downTo searchStart) {
            val prev = insns[j]
            if (!patchedFlag && prev.opcode == Opcode.SGET_OBJECT &&
                (prev as OneRegisterInstruction).registerA == encryptedReg &&
                prev.getReference<FieldReference>()?.let {
                    it.definingClass == "Ljava/lang/Boolean;" && it.name == "TRUE"
                } == true
            ) {
                method.replaceInstruction(
                    j,
                    "sget-object v$encryptedReg, Ljava/lang/Boolean;->FALSE:Ljava/lang/Boolean;"
                )
                patchedFlag = true
            } else if (!patchedMethod && prev.opcode == Opcode.CONST_STRING &&
                (prev as OneRegisterInstruction).registerA == methodReg
            ) {
                method.replaceInstruction(j, "const/16 v$methodReg, 0x0")
                patchedMethod = true
            } else if (!patchedHash && prev.opcode == Opcode.CHECK_CAST &&
                (prev as OneRegisterInstruction).registerA == hashReg
            ) {
                val getValIdx = ((j - 1) downTo searchStart).firstOrNull { k ->
                    insns[k].isLazyGetValue()
                } ?: throw PatchException("Missing Lk68.getValue before ${ref.name} at $i")
                for (k in getValIdx until j) {
                    method.replaceInstruction(k, "nop")
                }
                method.replaceInstruction(j, "const/16 v$hashReg, 0x0")
                patchedHash = true
            }
        }

        if (!patchedFlag || !patchedMethod || !patchedHash) {
            throw PatchException(
                "Incomplete metadata rewrite for ${ref.name} at $i " +
                    "(flag=$patchedFlag method=$patchedMethod hash=$patchedHash)"
            )
        }
        updatedMetadataCalls++
    }
    if (updatedMetadataCalls != 3) {
        throw PatchException("Expected 3 LocalMetadata update calls in om.a, found $updatedMetadataCalls")
    }
}

private fun patchAppBackupPlan(method: MutableMethod) {
    val insns = method.instructions.toList()
    val planInitIdx = insns.indexOfFirst { ins ->
        ins.opcode == Opcode.INVOKE_DIRECT_RANGE &&
            ins.getReference<MethodReference>()?.let {
                it.definingClass == BACKUP_PLAN && it.name == "<init>"
            } == true
    }
    if (planInitIdx < 0) {
        throw PatchException("Missing ll0.<init> in om.h")
    }

    val startReg = (insns[planInitIdx] as RegisterRangeInstruction).startRegister
    val hashReg = startReg + 4 // ll0.<init>(uz, fc3, Z, String passwordHash, mm, yj, Z)
    val igetIdx = ((planInitIdx - 1) downTo 0).firstOrNull { i ->
        insns[i].opcode == Opcode.IGET_OBJECT &&
            insns[i].getReference<FieldReference>()?.let {
                it.definingClass == "Lom;" && it.name == "p" && it.type == LAZY_DELEGATE
            } == true
    } ?: throw PatchException("Missing om.p lookup in om.h")

    val checkCastIdx = ((igetIdx + 1) until planInitIdx).firstOrNull { i ->
        insns[i].opcode == Opcode.CHECK_CAST &&
            (insns[i] as OneRegisterInstruction).registerA == hashReg
    } ?: throw PatchException("Missing String check-cast for om.p in om.h")

    if (!insns[igetIdx + 1].isLazyGetValue()) {
        throw PatchException("Expected Lk68.getValue after om.p in om.h")
    }
    for (k in igetIdx until checkCastIdx) {
        method.replaceInstruction(k, "nop")
    }
    method.replaceInstruction(checkCastIdx, "const/16 v$hashReg, 0x0")
}

private fun patchSbaAppDataMetadata(method: MutableMethod) {
    val insns = method.instructions
    val initIdx = insns.indexOfFirst { ins ->
        ins.opcode == Opcode.INVOKE_DIRECT_RANGE &&
            ins.getReference<MethodReference>()?.let {
                it.definingClass == SBA_APP_DATA_META && it.name == "<init>"
            } == true
    }
    if (initIdx < 0) {
        throw PatchException("Missing SbaAppDataArchiveMetadata.<init>")
    }

    val startReg = (insns[initIdx] as RegisterRangeInstruction).startRegister
    val encryptedReg = startReg + 10 // (this, kind, version, pkg, appId, verName, verCode, cache, de, comp, encrypted, ...)
    val loadIdx = ((initIdx - 1) downTo 0).firstOrNull { i ->
        val ins = insns[i]
        ins is OneRegisterInstruction && ins !is TwoRegisterInstruction && ins.registerA == encryptedReg
    } ?: throw PatchException("Missing encrypted boolean load before SbaAppDataArchiveMetadata.<init>")

    val loadIns = insns[loadIdx]
    if (loadIns !is NarrowLiteralInstruction || loadIns.narrowLiteral != 1) {
        throw PatchException("Unexpected encrypted constant ${loadIns.opcode} at $loadIdx")
    }
    method.replaceInstruction(loadIdx, "const/16 v$encryptedReg, 0x0")
}

private fun patchEmptyCharArrayCall(
    method: MutableMethod,
    passwordHelperMethod: String,
    label: String
) {
    val insns = method.instructions
    val callIdx = insns.indexOfFirst { ins ->
        ins.opcode == Opcode.INVOKE_STATIC &&
            ins.getReference<MethodReference>()?.let {
                it.definingClass == PASSWORD_HELPER &&
                    it.name == passwordHelperMethod &&
                    it.returnType == "[C"
            } == true
    }
    if (callIdx < 0) {
        throw PatchException("Missing r66.$passwordHelperMethod call for $label")
    }
    if (callIdx + 1 >= insns.size || insns[callIdx + 1].opcode != Opcode.MOVE_RESULT_OBJECT) {
        throw PatchException("Missing move-result-object after r66.$passwordHelperMethod for $label")
    }

    val destReg = (insns[callIdx + 1] as OneRegisterInstruction).registerA
    if (destReg >= 16) {
        throw PatchException("$label password register v$destReg exceeds 4-bit new-array limit")
    }
    method.replaceInstruction(callIdx, "const/4 v$destReg, 0x0")
    method.replaceInstruction(callIdx + 1, "new-array v$destReg, v$destReg, [C")
}

private fun patchFolderArchiveCreator(method: MutableMethod) {
    val insns = method.instructions
    val startIdx = (0 until insns.size - 1).firstOrNull { i ->
        insns[i].opcode == Opcode.IGET_OBJECT &&
            insns[i].getReference<FieldReference>()?.let {
                it.definingClass == FOLDER_CREATOR && it.type == FOLDER_BACKUP
            } == true &&
            insns[i + 1].opcode == Opcode.IGET_OBJECT &&
            insns[i + 1].getReference<FieldReference>()?.let {
                it.definingClass == FOLDER_BACKUP && it.name == "i" && it.type == LAZY_DELEGATE
            } == true
    } ?: throw PatchException("Missing FolderBackup.i lookup in wp3.f")

    val xq6Idx = ((startIdx + 2) until insns.size).firstOrNull { i ->
        insns[i].opcode == Opcode.NEW_INSTANCE &&
            insns[i].getReference<TypeReference>()?.type == LONG_BOX
    } ?: throw PatchException("Missing xq6 allocation after FolderBackup.i in wp3.f")

    val movePasswordIdx = xq6Idx - 1
    val moveIns = insns[movePasswordIdx]
    if (moveIns.opcode !in setOf(
            Opcode.MOVE_OBJECT,
            Opcode.MOVE_OBJECT_FROM16,
            Opcode.MOVE_OBJECT_16
        )
    ) {
        throw PatchException("Expected move-object before xq6 in wp3.f, found ${moveIns.opcode}")
    }

    val passwordReg = (moveIns as TwoRegisterInstruction).registerA
    method.replaceInstruction(startIdx, "const/16 v$passwordReg, 0x0")
    for (k in (startIdx + 1)..movePasswordIdx) {
        method.replaceInstruction(k, "nop")
    }
}

private fun Instruction.isLazyGetValue(): Boolean =
    (opcode == Opcode.INVOKE_VIRTUAL || opcode == Opcode.INVOKE_VIRTUAL_RANGE) &&
        getReference<MethodReference>()?.let {
            it.definingClass == LAZY_DELEGATE && it.name == "getValue"
        } == true

/**
 * The settings screens carry declarative "Encrypt…" rows (apps/messages/calls/folders
 * _encryption_on, summary "Encrypted with AEGIS-256 by default") that no code reads — with
 * this patch they would lie. Hide them right after each screen inflates, and retitle the
 * password-strategy row: the strategy still drives restore of previously encrypted
 * backups, so the row and screen stay reachable, just labelled restore-only.
 * Injected before every return of zc6.j; findPreference returns null on screens without
 * these keys, so other screens are untouched. v0/v1 are dead at every return point.
 */
private fun patchSettingsEncryptionRows(method: MutableMethod) {
    val registerCount = method.implementation?.registerCount
        ?: throw PatchException("zc6.j has no implementation")
    if (registerCount < 4) {
        throw PatchException("zc6.j register count $registerCount too small for settings row patch")
    }

    val hideKeys = listOf(
        "apps_encryption_on",
        "messages_encryption_on",
        "calls_encryption_on",
        "folders_encryption_on"
    )

    fun block(site: Int): String {
        val sb = StringBuilder()
        hideKeys.forEachIndexed { i, key ->
            sb.appendLine(
                """
                const-string v0, "$key"
                invoke-virtual {p0, v0}, Lzc6;->k(Ljava/lang/String;)Landroidx/preference/Preference;
                move-result-object v0
                if-eqz v0, :morphe_hide_${site}_$i
                const/4 v1, 0x0
                invoke-virtual {v0, v1}, Landroidx/preference/Preference;->D(Z)V
                :morphe_hide_${site}_$i
                """.trimIndent()
            )
        }
        sb.appendLine(
            """
            const-string v0, "encryption_password"
            invoke-virtual {p0, v0}, Lzc6;->k(Ljava/lang/String;)Landroidx/preference/Preference;
            move-result-object v0
            if-eqz v0, :morphe_retitle_$site
            const-string v1, "Encryption password strategy (restore only)"
            iput-object v1, v0, Landroidx/preference/Preference;->n:Ljava/lang/CharSequence;
            :morphe_retitle_$site
            """.trimIndent()
        )
        return sb.toString()
    }

    val returnIndices = method.instructions.indices.filter {
        method.instructions[it].opcode == Opcode.RETURN_VOID
    }
    if (returnIndices.isEmpty()) {
        throw PatchException("No return-void found in zc6.j")
    }
    // Descending so earlier indices stay valid while inserting.
    for ((site, index) in returnIndices.withIndex().reversed()) {
        method.addInstructionsWithLabels(index, block(site))
    }
}

/**
 * Wifi backups (wifi_networks.wfi) are not SBA archives: c49.b serialises an o49
 * ({"items":[WifiItem...]}) through the generic entity helper n84.g, which Conceal-encrypts
 * the JSON under the account UID. There is no empty-password branch, so plain wifi files
 * cannot be restored by the stock read path. Both hooks below sit in the generic helper
 * but gate on the o49 type — the only other n84.g caller passes an x11 (calls, y31) and
 * every other n84.a caller passes its own entity class — so no other entity changes.
 *
 * Write: o49 goes out as plain JSON, exactly what n84.h (saveToFile) does for plain
 * entities: Gson toJson via n84.c().i, then fc3.K. Injected at n84.g entry; v0 is dead
 * there and p0/p1 stay within 4-bit invoke range while registerCount <= 16.
 */
private fun patchWifiPlainWrite(method: MutableMethod) {
    val registerCount = method.implementation?.registerCount
        ?: throw PatchException("n84.g has no implementation")
    if (registerCount < 3 || registerCount > 16) {
        throw PatchException("n84.g register count $registerCount outside wifi write patch range")
    }

    method.addInstructionsWithLabels(0, """
        instance-of v0, p0, Lo49;
        if-eqz v0, :morphe_wifi_write_orig
        invoke-static {}, Ln84;->c()Lcom/google/gson/a;
        move-result-object v0
        invoke-virtual {v0, p0}, Lcom/google/gson/a;->i(Ljava/lang/Object;)Ljava/lang/String;
        move-result-object v0
        invoke-static {p1, v0}, Lfc3;->K(Lfc3;Ljava/lang/String;)V
        const/4 v0, 0x1
        return v0
        :morphe_wifi_write_orig
    """.trimIndent())
}

/**
 * Read: all three wifi reads (c49 merge-existing, m61 local list, sm4 cloud download)
 * call n84.a(file, o49.class). If the file is plain JSON (starts with '{', which the
 * Conceal container header 01 02 never does), parse it directly — the same fc3.H +
 * Gson fromJson n84.b uses for plain entities. Anything else falls through to the
 * original encrypted read, so pre-patch wifi backups keep restoring. Injected at
 * n84.a entry; v0-v2 are dead there.
 */
private fun patchWifiPlainRead(method: MutableMethod) {
    val registerCount = method.implementation?.registerCount
        ?: throw PatchException("n84.a has no implementation")
    if (registerCount < 5 || registerCount > 16) {
        throw PatchException("n84.a register count $registerCount outside wifi read patch range")
    }

    method.addInstructionsWithLabels(0, """
        const-class v0, Lo49;
        if-ne p1, v0, :morphe_wifi_read_orig
        invoke-virtual {p0}, Lfc3;->i()Z
        move-result v0
        if-eqz v0, :morphe_wifi_read_orig
        invoke-static {p0}, Lfc3;->H(Lfc3;)Ljava/lang/String;
        move-result-object v0
        if-eqz v0, :morphe_wifi_read_orig
        invoke-virtual {v0}, Ljava/lang/String;->length()I
        move-result v1
        if-eqz v1, :morphe_wifi_read_orig
        const/4 v1, 0x0
        invoke-virtual {v0, v1}, Ljava/lang/String;->charAt(I)C
        move-result v1
        const/16 v2, 0x7b
        if-ne v1, v2, :morphe_wifi_read_orig
        invoke-static {}, Ln84;->c()Lcom/google/gson/a;
        move-result-object v1
        invoke-virtual {v1, v0, p1}, Lcom/google/gson/a;->c(Ljava/lang/String;Ljava/lang/Class;)Ljava/lang/Object;
        move-result-object v0
        return-object v0
        :morphe_wifi_read_orig
    """.trimIndent())
}
