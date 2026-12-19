package com.tixrush.tixrush_backend.shared.error;

/**
 * The requested resource does not exist, or the caller may not know that it exists (404, {@code NOT_FOUND}).
 *
 * <p>Use the same message for "does not exist" and "belongs to someone else" so responses do not reveal other users'
 * resources.
 */
public class NotFoundException extends BusinessException {

    public NotFoundException(String clientMessage) {
        super(ErrorCode.NOT_FOUND, clientMessage);
    }
}
