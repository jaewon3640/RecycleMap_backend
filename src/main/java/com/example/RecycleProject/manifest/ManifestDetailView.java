package com.example.RecycleProject.manifest;

/**
 * W3 ManifestDetail 응답을 다른 모듈이 그대로 돌려줄 때 쓰는 타입. 실제 필드는 manifest.internal 의 ManifestDTO.Detail 이 갖고,
 * JSON 도 그 타입으로 나간다. 계근기 모듈의 수동 매칭 응답이 상세 API 와 같은 모양이 되게 한다.
 */
public interface ManifestDetailView {

    Long id();

    ManifestStatus status();
}
