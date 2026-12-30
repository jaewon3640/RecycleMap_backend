package com.example.RecycleProject.outbox;

/** 업무 변경을 밖으로 알릴 이벤트를 남기는 포트. 호출한 트랜잭션에 합류하므로 업무 변경과 함께 커밋되고 함께 롤백된다. */
public interface OutboxPort {

    String MANIFEST = "MANIFEST";
    String MANIFEST_STATUS_CHANGED = "MANIFEST_STATUS_CHANGED";

    /** payload 는 JSON 으로 저장한다. 위치추적이 꺼져 있으면(발행할 릴레이가 없다) 아무것도 쓰지 않는다 (계약 §3b-2). */
    void append(String aggregateType, long aggregateId, String eventType, Object payload);
}
