package com.safemedi.app.sefemedi

import com.safemedi.app.sefemedi.global.deployment.RollbackSchemaCheck
import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.runApplication
import org.springframework.data.jpa.repository.config.EnableJpaAuditing
import org.springframework.scheduling.annotation.EnableAsync
import org.springframework.scheduling.annotation.EnableScheduling
import kotlin.system.exitProcess

@EnableJpaAuditing(dateTimeProviderRef = "utcDateTimeProvider")
@EnableAsync
@EnableScheduling
@SpringBootApplication
class SefemediApplication

fun main(args: Array<String>) {
	if (args.firstOrNull() == "--check-rollback-schema") {
		exitProcess(if (RollbackSchemaCheck.check(args.getOrNull(1))) 0 else 1)
	}
	runApplication<SefemediApplication>(*args)
}
