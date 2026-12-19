package com.securepay.user.controller;

import com.securepay.user.exception.ForbiddenOperationException;
import com.securepay.user.model.CustomerFundingBody;
import com.securepay.user.model.CustomerFundingView;
import com.securepay.user.model.DecisionBody;
import com.securepay.user.model.FundingRequestBody;
import com.securepay.user.model.FundingStatus;
import com.securepay.user.model.FundingView;
import com.securepay.user.service.FundingService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** Funding by approval. A customer can never credit their own account; staff propose, other staff decide. */
@RestController
@RequestMapping("/users")
public class FundingController {
    private final FundingService funding;

    public FundingController(FundingService funding) {
        this.funding = funding;
    }

    @PostMapping("/funding-requests")
    @PreAuthorize("hasAuthority('FUNDING_REQUEST')")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public FundingView request(@Valid @RequestBody FundingRequestBody body, @AuthenticationPrincipal Jwt jwt) {
        return funding.request(body.customerId(), body.amount(), body.reason(), jwt.getSubject(), name(jwt));
    }

    @GetMapping("/funding-requests")
    @PreAuthorize("hasAnyAuthority('FUNDING_REQUEST', 'FUNDING_APPROVE')")
    public List<FundingView> list(@RequestParam(required = false) FundingStatus status, @RequestParam(defaultValue = "50") int size) {
        return funding.list(status, size);
    }

    @PostMapping("/funding-requests/{id:\\d+}/approve")
    @PreAuthorize("hasAuthority('FUNDING_APPROVE')")
    public FundingView approve(@PathVariable Long id, @Valid @RequestBody(required = false) DecisionBody body, @AuthenticationPrincipal Jwt jwt) {
        return funding.approve(id, jwt.getSubject(), name(jwt), body == null ? null : body.note());
    }

    @PostMapping("/funding-requests/{id:\\d+}/reject")
    @PreAuthorize("hasAuthority('FUNDING_APPROVE')")
    public FundingView reject(@PathVariable Long id, @Valid @RequestBody DecisionBody body, @AuthenticationPrincipal Jwt jwt) {
        return funding.reject(id, jwt.getSubject(), name(jwt), body.note());
    }

    @PostMapping("/funding-requests/{id:\\d+}/complete")
    @PreAuthorize("hasAuthority('FUNDING_APPROVE')")
    public FundingView complete(@PathVariable Long id) {
        return funding.complete(id);
    }

    /** A customer asks for money to be added to their own account; staff must still approve it. */
    @PostMapping("/me/funding-requests")
    @PreAuthorize("hasAuthority('FUNDING_REQUEST_OWN')")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public CustomerFundingView requestOwn(@Valid @RequestBody CustomerFundingBody body, @AuthenticationPrincipal Jwt jwt) {
        return funding.requestOwn(customerId(jwt), jwt.getSubject(), name(jwt), body.amount(), body.reason());
    }

    @GetMapping("/me/funding-requests")
    @PreAuthorize("hasAuthority('FUNDING_REQUEST_OWN')")
    public List<CustomerFundingView> listOwn(@RequestParam(defaultValue = "20") int size, @AuthenticationPrincipal Jwt jwt) {
        return funding.listOwn(customerId(jwt), size);
    }

    private static Long customerId(Jwt jwt) {
        Object cid = jwt.getClaim("cid");
        try {
            if (cid instanceof Number n) return n.longValue();
            if (cid != null) return Long.valueOf(cid.toString());
        } catch (NumberFormatException ignored) {
            // falls through to the refusal below
        }
        throw new ForbiddenOperationException("This sign-in has no banking profile");
    }

    private static String name(Jwt jwt) {
        String n = jwt.getClaimAsString("username");
        return n == null || n.isBlank() ? jwt.getSubject() : n;
    }
}
