package br.com.m4trixdev.api;

/**
 * The database rejected or failed an operation. The operation was rolled back as a whole.
 */
public final class StorageException extends RuntimeException {

    public StorageException(String message, Throwable cause) {
        super(message, cause);
    }
}
