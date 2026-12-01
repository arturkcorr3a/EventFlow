package br.pucrs.eventflow.iam.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Turns on the scheduled tasks of the {@code workers} package. */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
class SchedulingConfig {}
