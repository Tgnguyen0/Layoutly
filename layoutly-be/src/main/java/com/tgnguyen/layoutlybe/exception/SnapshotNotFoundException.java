package com.tgnguyen.layoutlybe.exception;

/** Snapshot khong con tren may chu. Ke thua IllegalArgumentException de code cu van bat duoc; GlobalExceptionHandler tra 404. */
public class SnapshotNotFoundException extends IllegalArgumentException {
    public SnapshotNotFoundException(String message) {
        super(message);
    }
}
