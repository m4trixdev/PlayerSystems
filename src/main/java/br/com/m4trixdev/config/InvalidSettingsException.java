package br.com.m4trixdev.config;

public final class InvalidSettingsException extends Exception {

    public InvalidSettingsException(String file, String key, String problem) {
        super(file + ": '" + key + "' " + problem);
    }
}
