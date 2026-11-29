package com.feurstagram.patches.creation

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.util.smali.ExternalLabel
import com.feurstagram.patches.quoicouview.addBridge
import com.feurstagram.patches.shared.Constants.EXTENSION

private const val SUPPORTED_VERSION = "456.0.0.53.78"
private const val MEDIUM = "Lcom/instagram/common/gallery/Medium;"
private const val LOCAL_MEDIUM = "Lcom/instagram/common/gallery/model/GalleryItem\$LocalGalleryMedium;"
private const val SPLIT = "Lcom/feurstagram/extension/StoryVideoSplit;"
private const val CLIP = "Lcom/feurstagram/extension/StoryVideoSplit\$Clip;"
private const val ORIGINAL_ARGS = "${MEDIUM}Ljava/lang/Integer;ZZ"

private object SingleVideoImportFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf(MEDIUM, "Ljava/lang/Integer;", "Z", "Z"),
    strings = listOf("gallery", "video_duration", "Camera is fully hidden."),
)

/** Split at the single-video import shared by the gallery's tap and direct paths. */
@Suppress("unused")
val storyVideoSplitPatch = bytecodePatch(
    name = "Split long story videos",
    description = "Opens a long video selected for a Story as consecutive one-minute clips.",
    default = true,
) {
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
        val importVideo = SingleVideoImportFingerprint.method
        val editor = importVideo.definingClass
        val controller = mutableClassDefBy(editor)

        controller.addBridge(
            "feurstagramTryStorySplit", listOf(MEDIUM, "Ljava/lang/Integer;", "Z", "Z"),
            "Z", registers = 12,
            """
                iget-object v0, p0, ${editor}->A0I:LX/071a;
                iget-object v0, v0, LX/071a;->A09:LX/0KMu;
                iget-object v0, v0, LX/0KMu;->A00:Ljava/lang/Object;
                sget-object v1, LX/01Tq;->A00:LX/01Tq;
                if-ne v0, v1, :original
                invoke-virtual { p1 }, ${MEDIUM}->EsS()Z
                move-result v0
                if-eqz v0, :original
                invoke-virtual { p1 }, ${MEDIUM}->getDuration()I
                move-result v2
                const v0, 60000
                if-le v2, v0, :original
                iget-object v1, p1, ${MEDIUM}->A0j:Ljava/lang/String;
                if-eqz v1, :file
                invoke-static { v1 }, Landroid/net/Uri;->parse(Ljava/lang/String;)Landroid/net/Uri;
                move-result-object v1
                goto :source
                :file
                iget-object v1, p1, ${MEDIUM}->A0e:Ljava/lang/String;
                if-eqz v1, :original
                new-instance v0, Ljava/io/File;
                invoke-direct { v0, v1 }, Ljava/io/File;-><init>(Ljava/lang/String;)V
                invoke-static { v0 }, Landroid/net/Uri;->fromFile(Ljava/io/File;)Landroid/net/Uri;
                move-result-object v1
                :source
                invoke-static { p3 }, Ljava/lang/Boolean;->valueOf(Z)Ljava/lang/Boolean;
                move-result-object v3
                invoke-static { p4 }, Ljava/lang/Boolean;->valueOf(Z)Ljava/lang/Boolean;
                move-result-object v4
                filled-new-array { p1, p2, v3, v4 }, [Ljava/lang/Object;
                move-result-object v4
                invoke-static { v4 }, Ljava/util/Arrays;->asList([Ljava/lang/Object;)Ljava/util/List;
                move-result-object v4
                iget-object v0, p0, ${editor}->A0A:Landroid/app/Activity;
                invoke-static { v0, v1, v2, p0, v4 }, ${SPLIT}->start(Landroid/app/Activity;Landroid/net/Uri;ILjava/lang/Object;Ljava/util/List;)Z
                move-result v0
                return v0
                :original
                const/4 v0, 0
                return v0
            """,
        )
        controller.addBridge(
            "feurstagramOpenStoryClips", listOf("Ljava/util/List;", "Ljava/util/List;"),
            "V", registers = 13,
            """
                invoke-interface { p1 }, Ljava/util/List;->isEmpty()Z
                move-result v0
                if-eqz v0, :split
                const/4 v0, 0
                invoke-interface { p2, v0 }, Ljava/util/List;->get(I)Ljava/lang/Object;
                move-result-object v1
                check-cast v1, $MEDIUM
                const/4 v0, 1
                invoke-interface { p2, v0 }, Ljava/util/List;->get(I)Ljava/lang/Object;
                move-result-object v2
                check-cast v2, Ljava/lang/Integer;
                const/4 v0, 2
                invoke-interface { p2, v0 }, Ljava/util/List;->get(I)Ljava/lang/Object;
                move-result-object v3
                check-cast v3, Ljava/lang/Boolean;
                invoke-virtual { v3 }, Ljava/lang/Boolean;->booleanValue()Z
                move-result v3
                const/4 v0, 3
                invoke-interface { p2, v0 }, Ljava/util/List;->get(I)Ljava/lang/Object;
                move-result-object v4
                check-cast v4, Ljava/lang/Boolean;
                invoke-virtual { v4 }, Ljava/lang/Boolean;->booleanValue()Z
                move-result v4
                invoke-virtual { p0, v1, v2, v3, v4 }, ${editor}->${importVideo.name}($ORIGINAL_ARGS)V
                return-void
                :split
                new-instance v2, Ljava/util/ArrayList;
                invoke-direct { v2 }, Ljava/util/ArrayList;-><init>()V
                invoke-interface { p1 }, Ljava/util/List;->iterator()Ljava/util/Iterator;
                move-result-object v1
                :next
                invoke-interface { v1 }, Ljava/util/Iterator;->hasNext()Z
                move-result v0
                if-eqz v0, :done
                invoke-interface { v1 }, Ljava/util/Iterator;->next()Ljava/lang/Object;
                move-result-object v0
                check-cast v0, $CLIP
                sget-object v3, ${MEDIUM}->A0r:LX/0JUo;
                iget-object v4, v0, ${CLIP}->file:Ljava/io/File;
                iget v5, v0, ${CLIP}->durationMs:I
                const/4 v6, 3
                invoke-virtual { v3, v4, v6, v5 }, LX/0JUo;->A06(Ljava/io/File;II)$MEDIUM
                move-result-object v3
                iget v5, v0, ${CLIP}->width:I
                iget v6, v0, ${CLIP}->height:I
                invoke-virtual { v3, v5, v6 }, ${MEDIUM}->A05(II)V
                invoke-virtual { v4 }, Ljava/io/File;->getAbsolutePath()Ljava/lang/String;
                move-result-object v4
                new-instance v5, $LOCAL_MEDIUM
                invoke-direct { v5, v3, v4 }, ${LOCAL_MEDIUM}-><init>(${MEDIUM}Ljava/lang/String;)V
                invoke-virtual { v2, v5 }, Ljava/util/ArrayList;->add(Ljava/lang/Object;)Z
                goto :next
                :done
                # Choose the editor's Separate format even if the last gallery session used Collage.
                move-object v9, v2
                new-instance v0, LX/0ZGU;
                const-string v1, "SEPARATE"
                const/4 v2, 0
                const/4 v3, 0
                const/4 v4, 0
                const/4 v5, 0
                const/4 v6, 0
                const/4 v7, 0
                invoke-direct/range { v0 .. v7 }, LX/0ZGU;-><init>(Ljava/lang/String;Ljava/util/List;IZZZZ)V
                move-object v1, v0
                move-object v0, p0
                move-object v2, v9
                const/4 v8, 0
                invoke-virtual/range { v0 .. v8 }, ${editor}->A0O(LX/0ZGU;Ljava/util/List;IZZZZZ)V
                return-void
            """,
        )
        importVideo.addInstructionsWithLabels(
            0,
            """
                invoke-virtual/range { p0 .. p4 }, ${editor}->feurstagramTryStorySplit($ORIGINAL_ARGS)Z
                move-result v0
                if-eqz v0, :original
                return-void
            """.trimIndent(),
            ExternalLabel("original", importVideo.instructions.first()),
        )
    }
}
