package br.com.m4trixdev.storage;

import java.sql.SQLException;

@FunctionalInterface
public interface SqlWork<T> {

    T run() throws SQLException;
}
