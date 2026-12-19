package com.example.RecycleProject.catalog.internal.domain;

import jakarta.annotation.Nullable;
import jakarta.persistence.*;
import lombok.Getter;

@Table(
        name = "trash_detail",
        uniqueConstraints = {
                @UniqueConstraint(
                        name = "uk_region_category",
                        columnNames = {"region_id", "category"}
                )
        },
        indexes = {
                @Index(name = "idx_trash_region_item", columnList = "region_id, itemName")
        })
@Getter
@Entity
public class TrashDetail {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "detail_id")
    private Long id;

    // region 모듈의 엔티티를 참조하지 않고 FK 값만 가진다 (DB 의 FK 제약은 그대로)
    @Column(name = "region_id")
    private Long regionId;


    @Enumerated(EnumType.STRING)
    private Category category;

    private String itemName;

    private String disposal_method; // 배출방법

    private String pre_treatment; // 전처리 방법

    private String caution; // 주의 사항

    public static TrashDetail createTrashDetail
            (Long regionId, Category category,
             String item_name, String disposal_method,
             String pre_treatment, String caution) {

        TrashDetail trashDetail = new TrashDetail();

        trashDetail.regionId = regionId;
        trashDetail.category = category;
        trashDetail.itemName = item_name;
        trashDetail.disposal_method = disposal_method;
        trashDetail.pre_treatment = pre_treatment;
        trashDetail.caution = caution;

        return trashDetail;
    }
}
