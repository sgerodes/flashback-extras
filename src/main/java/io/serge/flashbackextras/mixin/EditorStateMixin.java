package io.serge.flashbackextras.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.moulberry.flashback.keyframe.Keyframe;
import com.moulberry.flashback.keyframe.change.KeyframeChange;
import com.moulberry.flashback.keyframe.change.KeyframeChangeTickrate;
import com.moulberry.flashback.keyframe.impl.AudioKeyframe;
import com.moulberry.flashback.keyframe.types.AudioKeyframeType;
import com.moulberry.flashback.state.EditorScene;
import com.moulberry.flashback.state.EditorState;
import com.moulberry.flashback.state.KeyframeTrack;
import com.moulberry.flashback.state.RealTimeMapping;
import io.serge.flashbackextras.access.FlashbackExtrasEditorStateAccess;
import io.serge.flashbackextras.audio.AudioTimelineContext;
import io.serge.flashbackextras.config.FlashbackExtrasConfig;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.gen.Invoker;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

@Mixin(value = EditorState.class, remap = false)
public abstract class EditorStateMixin implements FlashbackExtrasEditorStateAccess {
    @Shadow @Final public transient AtomicInteger modCount;
    @Shadow private volatile transient RealTimeMapping realTimeMapping;
    @Shadow public abstract long acquireRead();
    @Shadow public abstract void release(long stamp);
    @Shadow public abstract EditorScene getCurrentScene(long stamp);

    @Unique private transient boolean flashbackExtras$cachedAudioFixesEnabled;

    @Invoker("getRealtimeMapping")
    protected abstract @Nullable RealTimeMapping flashbackExtras$invokeGetRealtimeMapping(long stamp);

    @Override
    public @Nullable RealTimeMapping flashbackExtras$getRealTimeMapping() {
        long stamp = this.acquireRead();
        try {
            return this.flashbackExtras$getRealTimeMapping(stamp);
        } finally {
            this.release(stamp);
        }
    }

    @Override
    public @Nullable RealTimeMapping flashbackExtras$getRealTimeMapping(long stamp) {
        return this.flashbackExtras$invokeGetRealtimeMapping(stamp);
    }

    @Inject(method = "getRealtimeMapping", at = @At("HEAD"))
    private void flashbackExtras$invalidateMappingOnToggle(long stamp, CallbackInfoReturnable<RealTimeMapping> cir) {
        boolean enabled = FlashbackExtrasConfig.isAudioTimelineFixesEnabled();
        if (this.flashbackExtras$cachedAudioFixesEnabled != enabled) {
            this.realTimeMapping = null;
            this.flashbackExtras$cachedAudioFixesEnabled = enabled;
        }
    }

    @WrapOperation(method = "getFirstAndLastTicksInTracks", at = @At(value = "INVOKE",
        target = "Lcom/moulberry/flashback/keyframe/Keyframe;getCustomWidthInTicks()F"))
    private float flashbackExtras$measureAudioWidth(Keyframe keyframe, Operation<Float> original, @Local long stamp) {
        if (!(keyframe instanceof AudioKeyframe) || !FlashbackExtrasConfig.isAudioTimelineFixesEnabled()) {
            return original.call(keyframe);
        }

        AudioTimelineContext.push(this.flashbackExtras$getRealTimeMapping(stamp), this.getCurrentScene(stamp));
        try {
            return original.call(keyframe);
        } finally {
            AudioTimelineContext.pop();
        }
    }

    @WrapOperation(method = "applyKeyframes(Lcom/moulberry/flashback/keyframe/handler/KeyframeHandler;FJ)V",
        at = @At(value = "INVOKE", target = "Lcom/moulberry/flashback/state/KeyframeTrack;createKeyframeChange(FLcom/moulberry/flashback/state/RealTimeMapping;)Lcom/moulberry/flashback/keyframe/change/KeyframeChange;"))
    private @Nullable KeyframeChange flashbackExtras$applyAudioMapping(KeyframeTrack track, float tick,
            @Nullable RealTimeMapping mapping, Operation<KeyframeChange> original) {
        if (!(track.keyframeType instanceof AudioKeyframeType) || !FlashbackExtrasConfig.isAudioTimelineFixesEnabled()) {
            return original.call(track, tick, mapping);
        }

        // Use Flashback's existing mapping without reacquiring the scene lock during playback.
        AudioTimelineContext.push(mapping);
        try {
            return original.call(track, tick, mapping);
        } finally {
            AudioTimelineContext.pop();
        }
    }

    @WrapMethod(method = "calculateRealtimeMappings(J)Lcom/moulberry/flashback/state/RealTimeMapping;")
    private RealTimeMapping flashbackExtras$calculateRealtimeMappings(long stamp, Operation<RealTimeMapping> original) {
        if (!FlashbackExtrasConfig.isAudioTimelineFixesEnabled()) {
            return original.call(stamp);
        }

        RealTimeMapping mapping = new RealTimeMapping(this.modCount.get());

        List<KeyframeTrack> applicableTracks = new ArrayList<>();
        int start = -1;
        int end = -1;
        int lastApplicableKeyframe = -1;

        for (KeyframeTrack keyframeTrack : this.getCurrentScene(stamp).keyframeTracks) {
            if (!keyframeTrack.enabled || keyframeTrack.keyframesByTick.isEmpty()) {
                continue;
            }

            Class<? extends KeyframeChange> keyframeChangeType = keyframeTrack.keyframeType.keyframeChangeType();
            if (keyframeChangeType == null || !KeyframeChangeTickrate.class.isAssignableFrom(keyframeChangeType)) {
                continue;
            }

            applicableTracks.add(keyframeTrack);

            int trackStart = keyframeTrack.keyframesByTick.firstKey();
            int trackEnd = keyframeTrack.keyframesByTick.lastKey();

            if (start < 0 || trackStart < start) {
                start = trackStart;
            }
            if (end < 0 || trackEnd > end) {
                end = trackEnd;
            }

            if (!keyframeTrack.keyframeType.neverApplyLastKeyframe()) {
                if (lastApplicableKeyframe < 0 || trackEnd > lastApplicableKeyframe) {
                    lastApplicableKeyframe = trackEnd;
                }
            }
        }

        if (applicableTracks.isEmpty() || start < 0 || end < 0) {
            return mapping;
        }

        float lastSpeed = 1.0f;

        for (int tick = start; tick <= end; tick++) {
            boolean foundTickrate = false;
            for (KeyframeTrack keyframeTrack : applicableTracks) {
                KeyframeChange change = keyframeTrack.createKeyframeChange(tick, mapping);
                if (!(change instanceof KeyframeChangeTickrate changeTickrate)) {
                    continue;
                }

                float newSpeed = changeTickrate.tickrate() / 20.0f;
                if (newSpeed != lastSpeed) {
                    lastSpeed = newSpeed;
                    mapping.addMapping(tick, newSpeed);
                }
                foundTickrate = true;
                break;
            }
            if (!foundTickrate && lastSpeed != 1.0f) {
                // Gaps between timelapse segments run at the normal playback rate.
                lastSpeed = 1.0f;
                mapping.addMapping(tick, 1.0f);
            }
        }

        for (KeyframeTrack keyframeTrack : applicableTracks) {
            KeyframeChange change = keyframeTrack.createKeyframeChange(end + 1, mapping);
            if (!(change instanceof KeyframeChangeTickrate changeTickrate)) {
                continue;
            }

            float newSpeed = changeTickrate.tickrate() / 20.0f;
            if (newSpeed != lastSpeed) {
                mapping.addMapping(end + 1, newSpeed);
            }
            return mapping;
        }

        for (KeyframeTrack keyframeTrack : applicableTracks) {
            if (!keyframeTrack.keyframeType.neverApplyLastKeyframe() && keyframeTrack.keyframesByTick.lastKey() == lastApplicableKeyframe) {
                KeyframeChange change = keyframeTrack.createKeyframeChange(lastApplicableKeyframe, mapping);
                if (!(change instanceof KeyframeChangeTickrate changeTickrate)) {
                    break;
                }

                float newSpeed = changeTickrate.tickrate() / 20.0f;
                if (newSpeed != lastSpeed) {
                    mapping.addMapping(end + 1, newSpeed);
                }
                return mapping;
            }
        }

        mapping.addMapping(end + 1, 1.0f);
        return mapping;
    }
}
