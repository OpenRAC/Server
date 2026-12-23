package com.openrac.hub.social;

import com.openrac.common.utils.auth.PlayerKeys;
import com.openrac.hub.model.Refusal;
import com.openrac.hub.social.model.MirrorImage;

import java.util.function.Consumer;

/**
 * Keeps the images other hubs send here, for the hubs this operator lists.
 */

final class MirrorReceiver {
    private final MirrorSettings settings;
    private final ForeignRecords records;

    /**
     * @param settings This hub's address and the hubs it mirrors.
     * @param records Where images are kept.
     */

    MirrorReceiver(MirrorSettings settings, ForeignRecords records) {
        this.settings = settings;
        this.records = records;
    }

    /**
     * Verifies and stores an image.
     * @param record The signed record.
     * @param admit Charges the identity before anything is stored.
     */

    void receive(String record, Consumer<String> admit) {
        String[] fields = record.split("\\|", 3);

        Refusal.OWNER.unless(fields.length == 3 && MirrorImages.isImage(record) && settings.authorities().contains(fields[1]));
        int end = record.lastIndexOf('|');

        Refusal.OWNER.unless(PlayerKeys.verify(fields[1], record.substring(0, end), record.substring(end + 1)));
        MirrorImage next = MirrorImages.read(record);

        Refusal.OWNER.unless(!settings.address().isEmpty() && settings.address().equals(next.target()));
        HomeQuota.requireSize(next.profile(), next.blob(), next.backup());
        admit.accept(next.root());

        String slot = ForeignRecords.getImageSlot(fields[1], next.root());
        String previous = records.get(slot);

        // The acknowledgement got lost on the way.
        if (record.equals(previous)) return;

        // An older image never replaces a newer one.
        if (previous != null) {
            MirrorImage old = MirrorImages.read(previous);

            Refusal.STALE.unless(next.revision() > old.revision() && next.identity() >= old.identity());
        }

        records.save(slot, next.root(), record);
    }
}
