package com.example.RecycleProject.manifest;

/**
 * 인계서가 취소됐다 (REQUESTED · ASSIGNED → CANCELLED). 인계서 UPDATE 를 DB 에 보낸 뒤, 같은 트랜잭션 안에서 발행한다.
 * 배차 모듈이 @EventListener(동기)로 받아 PLANNED 배차에서 그 정지점을 뺀다 (계약 §4d).
 * 리스너가 예외를 던지면(예: 배차 version 충돌 409) 취소도 함께 롤백된다.
 */
public record ManifestCancelled(Long manifestId) {
}
