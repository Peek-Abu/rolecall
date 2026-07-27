package com.rolecall.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class WebConfig implements WebMvcConfigurer {

  private final ApiKeyInterceptor apiKeyInterceptor;
  private final AdminIpAllowlistInterceptor adminIpAllowlistInterceptor;

  public WebConfig(
      ApiKeyInterceptor apiKeyInterceptor,
      AdminIpAllowlistInterceptor adminIpAllowlistInterceptor) {
    this.apiKeyInterceptor = apiKeyInterceptor;
    this.adminIpAllowlistInterceptor = adminIpAllowlistInterceptor;
  }

  @Override
  public void addInterceptors(InterceptorRegistry registry) {
    // Key check runs first so an unauthenticated caller gets 401 regardless of
    // origin, and the allowlist only ever narrows what a valid key can reach.
    registry.addInterceptor(apiKeyInterceptor).addPathPatterns("/v1/**");
    registry.addInterceptor(adminIpAllowlistInterceptor).addPathPatterns("/v1/admin/**");
  }
}
