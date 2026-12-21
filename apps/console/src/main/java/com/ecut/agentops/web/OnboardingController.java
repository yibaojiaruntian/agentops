package com.ecut.agentops.web;

import com.ecut.agentops.service.OnboardingService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 首次引导状态接口（按当前登录组织）。 */
@RestController
@RequestMapping("/api/onboarding")
public class OnboardingController {

    private final OnboardingService onboardingService;

    public OnboardingController(OnboardingService onboardingService) {
        this.onboardingService = onboardingService;
    }

    @GetMapping
    public ApiResponse<OnboardingService.OnboardingView> status() {
        return ApiResponse.ok(onboardingService.status());
    }
}
