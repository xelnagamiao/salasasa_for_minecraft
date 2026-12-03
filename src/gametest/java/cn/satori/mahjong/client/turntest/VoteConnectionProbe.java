package cn.satori.mahjong.client.turntest;

import cn.salasasa.local.NativeVoteTrace;
import java.util.UUID;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets="cn.salasasa.local.LocalMatch", remap=false)
abstract class VoteConnectionProbe {
    @Inject(method="connection", at=@At("RETURN"))
    private void observed(UUID user, boolean online, CallbackInfo ci) {
        if(Boolean.getBoolean("salasasa.qa.voteMembership")) NativeVoteTrace.connection(this,user,online);
    }
}
