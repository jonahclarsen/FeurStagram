package com.feurstagram.patches.creation

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.feurstagram.patches.quoicouview.addBridge
import com.feurstagram.patches.shared.Constants.EXTENSION

private const val SUPPORTED_VERSION = "456.0.0.53.78"
private const val MEDIUM = "Lcom/instagram/common/gallery/Medium;"
private const val GALLERY_ITEM = "Lcom/instagram/common/gallery/model/GalleryItem;"
private const val LOCAL_MEDIUM = "Lcom/instagram/common/gallery/model/GalleryItem\$LocalGalleryMedium;"
private const val BITMAP = "Landroid/graphics/Bitmap;"
private const val COVER_INDEX = "Ljava/lang/Integer;"
private const val SPLIT = "Lcom/feurstagram/extension/StoryVideoSplit;"
private const val CLIP = "Lcom/feurstagram/extension/StoryVideoSplit\$Clip;"
private const val SELECTION = "LX/0Nst;"
private const val GALLERY_MODEL = "LX/0GMy;"
private const val QUEUE_SELECTION = "${GALLERY_MODEL}->A1A(Ljava/util/List;)V"

private object StoryGalleryFingerprint : Fingerprint(
    name = "<init>",
    strings = listOf("igcam_gallery_grid_controller"),
)

/** Route a split video's files through the same queue as separate Story selections. */
@Suppress("unused")
val storyVideoSplitPatch = bytecodePatch(
    name = "Split long story videos",
    description = "Opens a long video selected from the Story gallery as consecutive one-minute clips.",
    default = true,
) {
    // The destination and selection queue types are obfuscated and tied to this release.
    compatibleWith(Compatibility(
        name = "Instagram",
        packageName = "com.instagram.android",
        apkFileType = ApkFileType.APK,
        targets = listOf(AppTarget(version = SUPPORTED_VERSION)),
    ))
    extendWith(EXTENSION)

    execute {
        // build.sh turns off the CLI's own version check.
        if (packageMetadata.versionName != SUPPORTED_VERSION) return@execute

        val gallery = StoryGalleryFingerprint.classDef.type
        val controller = mutableClassDefBy(gallery)
        val select = controller.methods.singleOrNull { it.name == "FvW" }
            ?: throw PatchException("Could not locate Story gallery tap handler")
        val queueCall = select.instructions.singleOrNull {
            it.opcode == Opcode.INVOKE_VIRTUAL && (it as ReferenceInstruction).reference.toString() == QUEUE_SELECTION
        } ?: throw PatchException("Could not locate Story selection queue")
        val queue = queueCall as FiveRegisterInstruction
        val modelLoad = select.instructions.take(queueCall.location.index).lastOrNull {
            it.opcode == Opcode.IGET_OBJECT && (it as TwoRegisterInstruction).registerA == queue.registerC &&
                (it as ReferenceInstruction).reference.toString() == "${gallery}->A0z:$GALLERY_MODEL"
        } as? TwoRegisterInstruction ?: throw PatchException("Could not locate Story gallery controller register")

        controller.addBridge(
            "feurstagramQueueStorySelection",
            listOf(GALLERY_MODEL, "Ljava/util/List;", gallery),
            "V", registers = 8,
            """
                iget-object v0, p2, ${gallery}->A0s:LX/0Opw;
                invoke-interface { v0 }, LX/0Opw;->Bi9()LX/0C9T;
                move-result-object v0
                sget-object v1, LX/01Tq;->A00:LX/01Tq;
                if-ne v0, v1, :original
                const/4 v0, 0
                invoke-interface { p1, v0 }, Ljava/util/List;->get(I)Ljava/lang/Object;
                move-result-object v0
                check-cast v0, $SELECTION
                iget-object v0, v0, ${SELECTION}->A01:$GALLERY_ITEM
                iget-object v0, v0, ${GALLERY_ITEM}->A02:$MEDIUM
                if-eqz v0, :original
                invoke-virtual { v0 }, ${MEDIUM}->EsS()Z
                move-result v1
                if-eqz v1, :original
                invoke-virtual { v0 }, ${MEDIUM}->getDuration()I
                move-result v2
                iget-object v1, v0, ${MEDIUM}->A0j:Ljava/lang/String;
                if-eqz v1, :original
                invoke-static { v1 }, Landroid/net/Uri;->parse(Ljava/lang/String;)Landroid/net/Uri;
                move-result-object v1
                iget-object v0, p2, ${gallery}->A0X:Landroid/app/Activity;
                invoke-static { v0, v1, v2, p2, p1 }, ${SPLIT}->start(Landroid/app/Activity;Landroid/net/Uri;ILjava/lang/Object;Ljava/util/List;)Z
                move-result v0
                if-nez v0, :done
                :original
                invoke-virtual { p0, p1 }, $QUEUE_SELECTION
                :done
                return-void
            """,
            AccessFlags.PRIVATE.value or AccessFlags.STATIC.value,
        )
        controller.addBridge(
            "feurstagramOpenStoryClips", listOf("Ljava/util/List;", "Ljava/util/List;"),
            "V", registers = 11,
            """
                invoke-interface { p1 }, Ljava/util/List;->isEmpty()Z
                move-result v0
                if-eqz v0, :split
                iget-object v0, p0, ${gallery}->A0z:$GALLERY_MODEL
                invoke-virtual { v0, p2 }, $QUEUE_SELECTION
                return-void
                :split
                const/4 v0, 0
                invoke-interface { p2, v0 }, Ljava/util/List;->get(I)Ljava/lang/Object;
                move-result-object v0
                check-cast v0, $SELECTION
                iget-object v7, v0, ${SELECTION}->A02:$COVER_INDEX
                new-instance v0, Ljava/util/ArrayList;
                invoke-direct { v0 }, Ljava/util/ArrayList;-><init>()V
                invoke-interface { p1 }, Ljava/util/List;->iterator()Ljava/util/Iterator;
                move-result-object v1
                :next
                invoke-interface { v1 }, Ljava/util/Iterator;->hasNext()Z
                move-result v2
                if-eqz v2, :done
                invoke-interface { v1 }, Ljava/util/Iterator;->next()Ljava/lang/Object;
                move-result-object v2
                check-cast v2, $CLIP
                sget-object v3, ${MEDIUM}->A0r:LX/0JUo;
                iget-object v4, v2, ${CLIP}->file:Ljava/io/File;
                iget v5, v2, ${CLIP}->durationMs:I
                const/4 v6, 3
                invoke-virtual { v3, v4, v6, v5 }, LX/0JUo;->A06(Ljava/io/File;II)$MEDIUM
                move-result-object v3
                iget v5, v2, ${CLIP}->width:I
                iget v6, v2, ${CLIP}->height:I
                invoke-virtual { v3, v5, v6 }, ${MEDIUM}->A05(II)V
                invoke-virtual { v4 }, Ljava/io/File;->getAbsolutePath()Ljava/lang/String;
                move-result-object v4
                new-instance v5, $LOCAL_MEDIUM
                invoke-direct { v5, v3, v4 }, ${LOCAL_MEDIUM}-><init>(${MEDIUM}Ljava/lang/String;)V
                new-instance v3, $SELECTION
                iget-object v2, v2, ${CLIP}->thumbnail:$BITMAP
                invoke-direct { v3, v2, v5, v7 }, ${SELECTION}-><init>(${BITMAP}${GALLERY_ITEM}${COVER_INDEX})V
                invoke-virtual { v0, v3 }, Ljava/util/ArrayList;->add(Ljava/lang/Object;)Z
                goto :next
                :done
                iget-object v1, p0, ${gallery}->A0z:$GALLERY_MODEL
                invoke-virtual { v1, v0 }, $QUEUE_SELECTION
                return-void
            """,
        )
        select.replaceInstruction(
            queueCall.location.index,
            "invoke-static { v${queue.registerC}, v${queue.registerD}, v${modelLoad.registerB} }, " +
                "${gallery}->feurstagramQueueStorySelection(${GALLERY_MODEL}Ljava/util/List;${gallery})V",
        )
    }
}
