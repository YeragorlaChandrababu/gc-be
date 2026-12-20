package com.gullycricket.platform

import org.springframework.boot.web.servlet.FilterRegistrationBean
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.web.filter.ShallowEtagHeaderFilter

@Configuration
class PublicRevalidation {
    // Compute the validator after visibility checks and serialization. A removed
    // publication must still return 404 even with a previously valid ETag.
    @Bean
    fun publicReadValidators(): FilterRegistrationBean<ShallowEtagHeaderFilter> {
        val filter = ShallowEtagHeaderFilter()
        return FilterRegistrationBean(filter).apply {
            addUrlPatterns("/api/v1/public/matches", "/api/v1/public/matches/*",
                "/api/v1/public/tournaments", "/api/v1/public/tournaments/*")
        }
    }
}
