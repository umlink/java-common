package com.example.platform.chat.storage;

import com.example.platform.chat.domain.ChatInputs.Access;
import com.example.platform.chat.domain.ChatInputs.Stored;
import java.time.Duration;

/** Private attachments and their previews. The caller authorizes the file before requesting access. */
public interface ObjectStorage {
    Duration MAX_LINK_TTL = Duration.ofMinutes(5);

    /**
     * Write the original and optional PNG preview. On partial failure report DEPENDENCY_UNAVAILABLE.
     * The caller keeps the STAGING row so cleanup can remove either object later.
     */
    void write(Stored file, byte[] data, byte[] preview);

    /** Return exactly the recorded bytes or report ATTACHMENT_UNAVAILABLE. Close any streams internally. */
    byte[] read(Stored file);

    /**
     * Remove the original and any preview. Missing objects count as success.
     * Throw on failure so the caller retains the row and can repeat the entire deletion.
     */
    void delete(Stored file);

    /**
     * Sign a download or, for images only, a preview or original. Reject other purposes with INVALID_INPUT.
     * Never exceed MAX_LINK_TTL or the draft expiry. Report NOT_FOUND if no valid lifetime remains.
     */
    Access access(Stored file, String purpose);
}
