package com.insurance.entities;


public enum CustomerPolicyStatus {
    PENDING_PAYMENT,
    ACTIVE,
    PAYMENT_DUE,
    GRACE_PERIOD,
    EXPIRED,
    LAPSED,
    CANCELLATION_REQUESTED,
    CANCELLED
}