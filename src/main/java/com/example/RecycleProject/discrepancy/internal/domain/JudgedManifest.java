package com.example.RecycleProject.discrepancy.internal.domain;

import com.example.RecycleProject.manifest.WeighedManifest;

import java.math.BigDecimal;
import java.util.Set;

/** 판정이 끝난 인계서. methods 가 비어 있으면 정상이다. */
public record JudgedManifest(WeighedManifest manifest, BigDecimal errorRate, Set<DiscrepancyMethod> methods) {
}
