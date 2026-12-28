package com.example.RecycleProject.manifest;

/**
 * 인계서 모듈이 "이 인계서가 아직 확정 전(PLANNED) 배차에 들어 있나?" 를 묻는 포트.
 * 인터페이스는 manifest 가 갖고, 구현은 배차(dispatch) 모듈이 한다 — 의존 방향은 dispatch → manifest 그대로라 순환이 없다.
 * 쓰는 곳: W3 /transitions 로 그런 인계서를 ASSIGNED 로 보내면 409 ALREADY_DISPATCHED (배차 확정으로만 배정, 계약 §4d).
 */
public interface DispatchMembershipPort {

    boolean isInPlannedDispatch(Long manifestId);
}
