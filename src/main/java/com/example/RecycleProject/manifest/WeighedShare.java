package com.example.RecycleProject.manifest;

import java.math.BigDecimal;

/** 계근 하나에서 이 인계서가 받은 순중량 (피드의 allocations 항목). */
public record WeighedShare(Long manifestId, BigDecimal netKg) {
}
