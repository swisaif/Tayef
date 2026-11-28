package fr.swisaif.tayef.server

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import org.slf4j.LoggerFactory

/** Tous les messages écrits dans le journal pendant [block] (messages formatés et exceptions). */
fun captureLogs(block: () -> Unit): List<String> {
    val root = LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME) as Logger
    val appender = ListAppender<ILoggingEvent>().apply { start() }
    root.addAppender(appender)
    try {
        block()
    } finally {
        root.detachAppender(appender)
    }
    return appender.list.map { event ->
        listOfNotNull(event.formattedMessage, event.throwableProxy?.let { "${it.className}: ${it.message}" }).joinToString(" | ")
    }
}
