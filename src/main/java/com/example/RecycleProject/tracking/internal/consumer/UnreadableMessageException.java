package com.example.RecycleProject.tracking.internal.consumer;

/** JSON 을 읽을 수 없는 메시지. 다시 해도 같으므로 재시도 없이 DLT 로 간다. */
public class UnreadableMessageException extends RuntimeException {

    UnreadableMessageException(String message, Throwable cause) {
        super(message, cause);
    }
}
