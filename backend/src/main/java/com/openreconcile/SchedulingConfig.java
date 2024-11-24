package com.openreconcile;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Turns on the scheduled retention job. */
@Configuration
@EnableScheduling
public class SchedulingConfig {}
