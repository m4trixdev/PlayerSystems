package br.com.m4trixdev.api.economy;

public enum TransactionStatus {
    SUCCESS,
    /** Zero, negative, more than two decimal places, or larger than the maximum balance. */
    INVALID_AMOUNT,
    /** One of the players never joined the server. */
    ACCOUNT_NOT_FOUND,
    INSUFFICIENT_FUNDS,
    /** The receiving account would go above the configured maximum balance. */
    BALANCE_LIMIT_EXCEEDED,
    /** A transfer whose sender and receiver are the same player. */
    SAME_ACCOUNT
}
