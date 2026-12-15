package com.travel.insurance.common.util;

import com.travel.insurance.common.domain.RecordSource;

/**
 * Claims and pre-authorizations that came from Minet are read-only here: Minet is the source of truth and changes
 * them through its webhooks. ADMIN, and code running without a signed-in user (events, jobs), may still change them.
 */
public final class MinetRecordGuard {

    private MinetRecordGuard() {
    }

    /** @throws IllegalStateException (409) when a signed-in non-admin edits a record whose source is MINET */
    public static void assertEditable(RecordSource source, String what) {
        if (source != RecordSource.MINET) {
            return;
        }
        boolean blocked = SecurityUtils.currentUser().map(user -> !"ADMIN".equals(user.role())).orElse(false);
        if (blocked) {
            throw new IllegalStateException("This " + what + " was created in Minet and is read-only here");
        }
    }
}
