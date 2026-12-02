package com.travel.insurance.visitor;

import com.travel.insurance.visitor.dto.AgeGroupVisitorCount;
import com.travel.insurance.visitor.dto.CountryVisitorCount;
import com.travel.insurance.visitor.dto.InsurerAgeGroupVisitorCount;
import com.travel.insurance.visitor.dto.InsurerVisitorCount;
import com.travel.insurance.visitor.dto.FetchedByInsurerUpdateRequest;
import com.travel.insurance.visitor.dto.FetchedByInsurerUpdateResponse;
import com.travel.insurance.visitor.dto.InsurerVisitorResponse;
import com.travel.insurance.visitor.dto.InsurerVisitorTrendBucket;
import com.travel.insurance.visitor.dto.TrendPeriod;
import com.travel.insurance.visitor.dto.VisitorDetailResponse;
import com.travel.insurance.visitor.dto.VisitorEntryExitUpdate;
import com.travel.insurance.visitor.dto.VisitorRequest;
import com.travel.insurance.visitor.dto.VisitorResponse;
import com.travel.insurance.visitor.dto.VisitorStatusUpdate;
import com.travel.insurance.visitorbenefit.VisitorBenefitService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/visitors")
@RequiredArgsConstructor
public class VisitorController {

    private final VisitorService visitorService;
    private final VisitorBenefitService visitorBenefitService;

    @PostMapping
    public ResponseEntity<VisitorResponse> create(@Valid @RequestBody VisitorRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(visitorService.create(request));
    }

    @GetMapping("/exempt-nationalities")
    public ResponseEntity<List<String>> getExemptNationalities() {
        return ResponseEntity.ok(visitorService.getExemptNationalities());
    }

    @GetMapping("/{id}")
    public ResponseEntity<VisitorDetailResponse> getById(@PathVariable UUID id) {
        return ResponseEntity.ok(toDetail(visitorService.getById(id)));
    }

    @GetMapping("/by-passport")
    public ResponseEntity<VisitorDetailResponse> getByPassportNumber(
            @RequestParam String passportNumber) {
        return ResponseEntity.ok(toDetail(visitorService.getByPassportNumber(passportNumber)));
    }

    @GetMapping("/by-policy")
    public ResponseEntity<List<VisitorDetailResponse>> listByPolicyId(@RequestParam UUID policyId) {
        return ResponseEntity.ok(visitorService.listByPolicyId(policyId).stream()
                .map(this::toDetail)
                .toList());
    }

    @GetMapping
    public ResponseEntity<Page<VisitorResponse>> list(
            @RequestParam(required = false) UUID insurerId, Pageable pageable) {
        return ResponseEntity.ok(visitorService.list(insurerId, pageable));
    }

    @GetMapping("/by-insurer")
    public ResponseEntity<Page<InsurerVisitorResponse>> listByInsurer(
            @RequestParam UUID insurerId, Pageable pageable) {
        return ResponseEntity.ok(visitorService.listByInsurer(insurerId, pageable));
    }

    @GetMapping("/distribution-by-insurer")
    public ResponseEntity<List<InsurerVisitorCount>> distributionByInsurer(
            @RequestParam(required = false) Integer month,
            @RequestParam(required = false) Integer year,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        if (from != null || to != null) {
            return ResponseEntity.ok(visitorService.countByInsurerBetween(from, to));
        }
        return ResponseEntity.ok(visitorService.countByInsurer(month, year));
    }

    @GetMapping("/trend-by-insurer")
    public ResponseEntity<List<InsurerVisitorTrendBucket>> trendByInsurer(
            @RequestParam(defaultValue = "MONTHLY") TrendPeriod period,
            @RequestParam(required = false) UUID insurerId) {
        return ResponseEntity.ok(visitorService.trendByInsurer(period, insurerId));
    }

    @GetMapping("/distribution-by-country")
    public ResponseEntity<List<CountryVisitorCount>> distributionByCountry(
            @RequestParam(required = false) String country,
            @RequestParam(required = false) Integer month,
            @RequestParam(required = false) Integer year) {
        return ResponseEntity.ok(visitorService.countByCountry(country, month, year));
    }

    @GetMapping("/distribution-by-age-group")
    public ResponseEntity<List<AgeGroupVisitorCount>> distributionByAgeGroup() {
        return ResponseEntity.ok(visitorService.countByAgeGroup());
    }

    @GetMapping("/distribution-by-insurer-and-age-group")
    public ResponseEntity<List<InsurerAgeGroupVisitorCount>> distributionByInsurerAndAgeGroup(
            @RequestParam(required = false) Integer month,
            @RequestParam(required = false) Integer year,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ResponseEntity.ok(visitorService.countByInsurerAndAgeGroup(month, year, from, to));
    }

    @PutMapping("/{id}")
    public ResponseEntity<VisitorResponse> update(@PathVariable UUID id,
                                                  @Valid @RequestBody VisitorRequest request) {
        return ResponseEntity.ok(visitorService.update(id, request));
    }

    @PatchMapping("/{id}/status")
    public ResponseEntity<VisitorResponse> updateVisitorStatus(@PathVariable UUID id,
                                                  @Valid @RequestBody VisitorStatusUpdate visitorStatusUpdate) {
        return ResponseEntity.ok(visitorService.updateVisitorStatus(id, visitorStatusUpdate));
    }

    @PatchMapping("/by-passport/status")
    public ResponseEntity<VisitorResponse> updateVisitorStatusByPassportNumber(
            @RequestParam String passportNumber,
            @Valid @RequestBody VisitorStatusUpdate visitorStatusUpdate) {
        return ResponseEntity.ok(
                visitorService.updateVisitorStatusByPassportNumber(passportNumber, visitorStatusUpdate));
    }

    @PatchMapping("/by-passport/entry-exit")
    public ResponseEntity<VisitorResponse> updateEntryExitByPassportNumber(
            @RequestParam String passportNumber,
            @Valid @RequestBody VisitorEntryExitUpdate entryExitUpdate) {
        return ResponseEntity.ok(
                visitorService.updateEntryExitByPassportNumber(passportNumber, entryExitUpdate));
    }

    @PatchMapping("/by-passport/fetched-by-insurer")
    public ResponseEntity<FetchedByInsurerUpdateResponse> updateFetchedByInsurer(
            @RequestParam boolean fetchedByInsurer,
            @Valid @RequestBody FetchedByInsurerUpdateRequest request) {
        return ResponseEntity.ok(visitorService.updateFetchedByInsurerByPassportNumbers(
                request.passportNumbers(), fetchedByInsurer));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        visitorService.delete(id);
        return ResponseEntity.noContent().build();
    }

    private VisitorDetailResponse toDetail(VisitorResponse visitor) {
        return VisitorDetailResponse.of(
                visitor, visitorBenefitService.listAllByVisitor(visitor.id()));
    }
}
