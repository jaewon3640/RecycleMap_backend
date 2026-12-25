package com.example.RecycleProject.catalog.internal.domain;

import com.example.RecycleProject.catalog.WasteTypeView;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 사업장폐기물 종류 마스터 (구 TrashDetail 의 B2B 버전). 코드·이름·처리방법. */
@Entity
@Table(name = "waste_type")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class WasteType {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "waste_type_id")
    private Long id;

    @Column(nullable = false, length = 20)
    private String code;

    @Column(nullable = false, length = 100)
    private String name;

    @Column(name = "treatment_method", length = 100)
    private String treatmentMethod;

    public WasteTypeView toView() {
        return new WasteTypeView(id, code, name);
    }
}
