package io.premiumspread.interfaces.scheduling

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty

@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
@ConditionalOnProperty(prefix = "batch.scheduling", name = ["enabled"], havingValue = "true", matchIfMissing = true)
annotation class ConditionalOnBatchScheduling
