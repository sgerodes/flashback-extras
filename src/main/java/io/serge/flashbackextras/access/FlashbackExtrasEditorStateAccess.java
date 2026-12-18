package io.serge.flashbackextras.access;

import com.moulberry.flashback.state.RealTimeMapping;
import org.jetbrains.annotations.Nullable;

public interface FlashbackExtrasEditorStateAccess {
    @Nullable RealTimeMapping flashbackExtras$getRealTimeMapping();
    @Nullable RealTimeMapping flashbackExtras$getRealTimeMapping(long stamp);
}

