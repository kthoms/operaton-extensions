/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.shopify;

import java.util.List;

/**
 * Shopify answered a call with an error: an HTTP status outside 2xx, top-level GraphQL {@code errors}
 * (with codes such as {@code THROTTLED}, {@code ACCESS_DENIED}, {@code SHOP_INACTIVE}), {@code userErrors}
 * of a mutation, a resource that does not exist ({@code NOT_FOUND}) or a webhook whose signature does not
 * verify ({@code INVALID_WEBHOOK}). The exception message names the call, the status and the codes only:
 * Shopify's message texts can quote record values (an email address, a tag), and exception messages end up
 * in the engine database as incident messages. The texts are available through {@link #getDetail()} for
 * code that catches the exception.
 */
public class ShopifyApiException extends ShopifyException {

    private static final long serialVersionUID = 1L;

    private final int status;
    private final List<String> codes;
    private final String errorCode;
    private final String detail;
    private final boolean technical;

    public ShopifyApiException(
            String message, int status, List<String> codes, String errorCode, String detail, boolean technical) {
        super(message);
        this.status = status;
        this.codes = List.copyOf(codes);
        this.errorCode = errorCode;
        this.detail = detail;
        this.technical = technical;
    }

    /** The HTTP status of the answer; 200 for GraphQL errors and user errors inside a successful answer. */
    public int getStatus() {
        return status;
    }

    /**
     * The codes of the answer: the {@code extensions.code} of each top-level error, or the {@code code} of
     * each user error that has one; possibly empty.
     */
    public List<String> getCodes() {
        return codes;
    }

    /**
     * The code a {@code bpmnErrorCodes} entry is compared with: the first user error code, {@code
     * USER_ERROR} for user errors without a code, {@code NOT_FOUND}, {@code INVALID_WEBHOOK}, the first
     * top-level error code, or {@code HTTP_<status>}.
     */
    public String getErrorCode() {
        return errorCode;
    }

    /** Shopify's message texts; can quote record data, so they are never part of the exception message. */
    public String getDetail() {
        return detail;
    }

    /**
     * Whether this failure describes the credentials, the permissions, the rate limit, the shop's state, the
     * query or Shopify itself rather than the record: those are never turned into BPMN errors.
     */
    public boolean isTechnical() {
        return technical;
    }
}
