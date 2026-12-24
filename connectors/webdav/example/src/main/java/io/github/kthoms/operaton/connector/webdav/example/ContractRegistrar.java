/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav.example;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.variable.value.FileValue;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Registers the contract scan that the inbound poller delivered (the file variable {@code webdavFile}) in the table
 * {@code contracts} and sets the variables {@code customer} and {@code contractNo} that the following WebDAV tasks use
 * for the target folder. A scan that was registered before (the poller delivers at-least-once) is left as it is
 * instead of failing. A file whose name is not {@code contract-<customer>-<year>-<number>.pdf} is not a contract scan
 * and fails the task, which creates an incident.
 */
@Component("contractRegistrar")
public class ContractRegistrar implements JavaDelegate {

    static final Pattern FILE_NAME = Pattern.compile("contract-([A-Za-z0-9]{2,20})-(\\d{4})-(\\d{3})\\.pdf");

    private final JdbcTemplate jdbc;

    public ContractRegistrar(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void execute(DelegateExecution execution) {
        String fileName = (String) execution.getVariable("webdavFileName");
        Matcher name = FILE_NAME.matcher(fileName);
        if (!name.matches()) {
            throw new IllegalArgumentException("'" + fileName
                    + "' is not a contract scan: the name must be contract-<customer>-<year>-<number>.pdf");
        }
        FileValue file = execution.getVariableTyped("webdavFile");
        String customer = name.group(1).toUpperCase(Locale.ROOT);
        String contractNo = customer + "-" + name.group(2) + "-" + name.group(3);
        // the server may report no size (webdavSize is then null): the size is taken from the file itself
        Long reported = (Long) execution.getVariable("webdavSize");
        long size = reported != null ? reported : sizeOf(file);
        jdbc.update(
                "INSERT INTO contracts (contract_no, customer, source_file, size_bytes) VALUES (?, ?, ?, ?) "
                        + "ON CONFLICT (contract_no) DO NOTHING",
                contractNo,
                customer,
                file.getFilename(),
                size);
        execution.setVariable("customer", customer);
        execution.setVariable("contractNo", contractNo);
    }

    private static long sizeOf(FileValue file) {
        try (InputStream stream = file.getValue()) {
            if (stream == null) {
                throw new IllegalStateException("the file variable webdavFile has no content, the size is unknown");
            }
            return stream.transferTo(OutputStream.nullOutputStream());
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read webdavFile to find its size", e);
        }
    }
}
