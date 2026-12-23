package com.openrac.server.game.ui;

import com.openrac.common.utils.logger.Log;
import com.openrac.server.system.constants.UiConstants;

import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/**
 * The calls to the host's program about one session. They run one at a time, so the answers
 * arrive in the order of the player's choices.
 */

public final class HookCalls {
    private CompletableFuture<Void> last = CompletableFuture.completedFuture(null);
    private int waiting;

    /**
     * Makes a call once the ones before it are answered.
     * @param call Starts the call.
     * @return Whether there was room to wait.
     */

    synchronized boolean add(Supplier<CompletableFuture<Void>> call) {
        // A slow program must not collect calls.
        if (waiting == UiConstants.MAX_HOOK_CALLS) return false;

        waiting++;
        last = last.thenCompose(done -> call.get()).handle((done, failure) -> {
            // The next call is made whatever became of this one.
            if (failure != null) Log.warning("UI hook drop=no-reply " + failure.getMessage());

            finish();
            return null;
        });

        return true;
    }

    /**
     * Makes room for another call.
     */

    private synchronized void finish() {
        waiting--;
    }
}
