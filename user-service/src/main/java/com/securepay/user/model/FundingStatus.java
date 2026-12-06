package com.securepay.user.model;

/** PENDING (awaiting a second person) -> APPROVED (decided, credit not yet confirmed) -> POSTED; or REJECTED / EXPIRED. */
public enum FundingStatus { PENDING, APPROVED, POSTED, REJECTED, EXPIRED }
