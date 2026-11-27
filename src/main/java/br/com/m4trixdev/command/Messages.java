package br.com.m4trixdev.command;

import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

import java.time.Duration;

final class Messages {

    private Messages() {
    }

    static void info(Audience audience, String text) {
        audience.sendMessage(Component.text(text, NamedTextColor.GRAY));
    }

    static void success(Audience audience, String text) {
        audience.sendMessage(Component.text(text, NamedTextColor.GREEN));
    }

    static void error(Audience audience, String text) {
        audience.sendMessage(Component.text(text, NamedTextColor.RED));
    }

    static String duration(Duration duration) {
        long hours = duration.toHours();
        int minutes = duration.toMinutesPart();
        if (hours > 0) {
            return hours + "h " + minutes + "m";
        }
        return minutes > 0 ? minutes + "m " + duration.toSecondsPart() + "s" : duration.toSecondsPart() + "s";
    }
}
