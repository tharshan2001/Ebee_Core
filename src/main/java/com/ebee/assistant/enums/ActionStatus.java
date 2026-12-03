package com.ebee.assistant.enums;

public enum ActionStatus {
    /** Waiting for the person who prepared it. */
    PENDING,
    /** Approved; the order is being created. Left here if that was interrupted, so it is never run twice. */
    EXECUTING,
    EXECUTED,
    REJECTED
}
