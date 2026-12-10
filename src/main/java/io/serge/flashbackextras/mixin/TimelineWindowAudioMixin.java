package io.serge.flashbackextras.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.moulberry.flashback.editor.ui.windows.TimelineWindow;
import com.moulberry.flashback.playback.ReplayServer;
import com.moulberry.flashback.record.FlashbackMeta;
import com.moulberry.flashback.state.EditorScene;
import com.moulberry.flashback.state.EditorState;
import io.serge.flashbackextras.access.FlashbackExtrasEditorStateAccess;
import io.serge.flashbackextras.audio.AudioTimelineContext;
import io.serge.flashbackextras.config.FlashbackExtrasConfig;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = TimelineWindow.class, remap = false)
public abstract class TimelineWindowAudioMixin {
    @Shadow private static EditorState editorState;
    @Shadow private static EditorScene editorScene;
    @Shadow private static long editorSceneStamp;

    @WrapOperation(method = "render", at = @At(value = "INVOKE",
        target = "Lcom/moulberry/flashback/editor/ui/windows/TimelineWindow;renderInner(Lcom/moulberry/flashback/playback/ReplayServer;Lcom/moulberry/flashback/record/FlashbackMeta;)V"))
    private static void flashbackExtras$renderWithAudioMapping(ReplayServer server, FlashbackMeta metadata, Operation<Void> original) {
        if (!FlashbackExtrasConfig.isAudioTimelineFixesEnabled()) {
            original.call(server, metadata);
            return;
        }

        var access = (FlashbackExtrasEditorStateAccess) editorState;
        AudioTimelineContext.push(access.flashbackExtras$getRealTimeMapping(editorSceneStamp), editorScene);
        try {
            original.call(server, metadata);
        } finally {
            AudioTimelineContext.pop();
        }
    }
}

