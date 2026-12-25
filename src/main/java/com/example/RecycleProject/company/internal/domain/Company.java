package com.example.RecycleProject.company.internal.domain;

import com.example.RecycleProject.company.CompanyLocation;
import com.example.RecycleProject.company.CompanyRole;
import com.example.RecycleProject.company.CompanySource;
import com.example.RecycleProject.company.CompanyView;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 사업장 (배출 · 운반 · 처리). 데이터는 시드(SYNTH) 또는 공공데이터(PUBLIC)로만 들어온다. */
@Entity
@Table(name = "company")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Company {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "company_id")
    private Long id;

    @Column(nullable = false, length = 100)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private CompanyRole role;

    @Column(name = "biz_no", length = 20)
    private String bizNo;

    private String address;

    private Double lat;

    private Double lng;

    @Column(length = 50)
    private String district;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private CompanySource source;

    public CompanyView toView() {
        return new CompanyView(id, name, role, district);
    }

    public CompanyLocation toLocation() {
        return new CompanyLocation(id, name, role, lat, lng);
    }
}
