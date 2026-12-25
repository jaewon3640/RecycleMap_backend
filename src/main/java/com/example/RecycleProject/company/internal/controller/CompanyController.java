package com.example.RecycleProject.company.internal.controller;

import com.example.RecycleProject.company.CompanyRole;
import com.example.RecycleProject.company.CompanyView;
import com.example.RecycleProject.company.internal.service.CompanyService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** GET /api/companies?role=PROCESSOR|TRANSPORTER → [{id, name, role, district}] (계약 §4 보조 조회) */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/companies")
public class CompanyController {

    private final CompanyService companyService;

    @GetMapping
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<List<CompanyView>> companies(@RequestParam(required = false) CompanyRole role) {
        return ResponseEntity.ok(companyService.findAll(role));
    }
}
