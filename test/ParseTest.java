package com.haloapps.pilot;

import java.time.LocalDateTime;

/** Sums, times and small commands. */
public final class ParseTest {
    static int n, bad;
    static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 26, 14, 30); // a Saturday
    static void ok(String what, Object want, Object got) { n++; if (!java.util.Objects.equals(want, got)) { bad++; System.out.println("FAIL " + what + ": wanted " + want + ", got " + got); } }
    static void sum(String s, String want) { ok(s, want == null ? null : "That's " + want, Parse.math(s)); }
    static void act(String s, String want) { Parse.Act a = Parse.act(s, NOW); ok(s, want, a == null ? null : (a.kind() + " " + a.name() + (a.at() == null ? "" : " " + a.at()) + (a.text().isEmpty() ? "" : " [" + a.text() + "]") + (a.number() == 0 ? "" : " " + Parse.show(a.number()))).replaceAll(" +", " ").trim()); }

    public static void main(String[] x) {
        for (String[] s : new String[][] {{"two hundred and five", "205"}, {"twenty five", "25"}, {"seven thirty", "7 30"}, {"a hundred", "100"}, {"two thousand five hundred", "2500"}, {"three point one four", "3.14"}, {"one lakh", "100000"}, {"nineteen", "19"}, {"five and six", "5 and 6"}, {"1,250", "1250"}, {"twenty-one", "21"}}) ok(s[0], s[1], Parse.digits(s[0]));
        sum("What is twenty five times four?", "100"); sum("what's 15 percent of 80", "12"); sum("fifteen percent off eighty dollars", "68"); sum("five plus six minus two", "9"); sum("ten divided by four", "2.5"); sum("12 into 12", "144"); sum("square root of 144", "12"); sum("nine squared", "81"); sum("add five and seven", "12"); sum("subtract 5 from 20", "15"); sum("half of 90", "45"); sum("two plus three times four", "14"); sum("one hundred and twenty times three", "360"); sum("10 / 3", "3.33");
        sum("5 miles in kilometers", "8.05 kilometres"); sum("how many grams in a pound", "453.59 grams"); sum("100 fahrenheit to celsius", "37.8 degrees Celsius"); sum("how many minutes in 3 hours", "180 minutes");
        for (String s : new String[] {"what is the capital of France", "open the clock", "text Sam that I will be there by seven", "remind me at five", "call 911", "minus", "seven thirty", "what is 5"}) sum(s, null);
        act("What time is it?", "time"); act("what's the date today", "date"); act("how much battery do I have left", "battery");
        act("Turn on Bluetooth.", "set bluetooth 1"); act("turn off mobile data", "set mobile data"); act("turn the wifi on", "set wifi 1"); act("switch on the flashlight", "set torch 1"); act("turn on airplane mode", "set airplane mode 1"); act("disable location", "set location"); act("turn on the kitchen lights", null);
        act("Set a timer for ten minutes", "timer 600"); act("timer for one hour and thirty minutes", "timer 5400"); act("set a 5 minute timer", "timer 300"); act("start a timer for a minute", "timer 60"); act("set a timer for half an hour", "timer 1800"); act("set a timer for two and a half minutes", "timer 150"); act("set a timer", "timer");
        act("Set an alarm for seven", "alarm 2026-12-26T19:00"); act("set an alarm for seven thirty a.m.", "alarm 2026-12-27T07:30"); act("wake me up at 6 tomorrow", "alarm 2026-12-27T06:00"); act("set alarm for 5 pm", "alarm 2026-12-26T17:00"); act("set an alarm at quarter to eight in the morning", "alarm 2026-12-27T07:45"); act("set an alarm for four", "alarm 2026-12-26T16:00"); act("wake me up in 20 minutes", "alarm 2026-12-26T14:50"); act("set an alarm", "alarm"); act("set an alarm for 7 o'clock tomorrow morning", "alarm 2026-12-27T07:00"); act("set my alarm for half past six", "alarm 2026-12-26T18:30");
        act("Remind me to call mom at five", "remind 2026-12-26T17:00 [call mom]"); act("remind me tomorrow at 9 to pay rent", "remind 2026-12-27T09:00 [pay rent]"); act("remind me in two hours to check the oven", "remind 2026-12-26T16:30 [check the oven]"); act("remind me on January 5 at 3 pm to renew insurance", "remind 2027-01-05T15:00 [renew insurance]"); act("remind me to buy milk", "remind [buy milk]"); act("remind me on Monday to call the bank", "remind 2026-12-28T09:00 [call the bank]"); act("remind me to take 2 pills at 8 pm", "remind 2026-12-26T20:00 [take 2 pills]"); act("remind me tonight to lock the door", "remind 2026-12-26T20:00 [lock the door]"); act("remind me the day after tomorrow at noon to eat", "remind 2026-12-28T12:00 [eat]");
        act("Add dentist to my calendar on Friday at 3", "event 2027-01-01T15:00 [dentist]"); act("add lunch with Priya to my calendar tomorrow at noon", "event 2026-12-27T12:00 [lunch with priya]"); act("schedule a meeting on January 12th at 10 am", "event 2027-01-12T10:00 [meeting]");
        act("cancel my alarm", "cancel alarm"); act("cancel all timers", "cancel timer [all]"); act("what alarms do I have", "list alarm"); act("how much time is left on my timer", "list timer"); act("delete my reminders", "cancel remind [all]");
        act("volume up", "volume up"); act("set the volume to fifty percent", "volume to 50"); act("mute", "volume to"); act("pause the music", "media pause"); act("play music", "media play"); act("next song", "media next"); act("play Shape of You on Spotify", null); act("skip this song", "media next");
        act("Call Sam", "call sam"); act("call mom on WhatsApp", null); act("Text Sam, that I will be there by seven", "text [Sam that I will be there by seven]"); act("send a message to Priya on Instagram", null); act("send a text to Sam saying hi", "text [Sam saying hi]");
        for (String s : new String[] {"open Instagram", "search for shoes", "what is the weather tomorrow", "who won the game", "order a pizza", "set my status to busy", "play the video", "stop"}) act(s, null);
        ok("message", "I'll be late", Parse.message("that I'll be late")); ok("length", "1 hour 5 minutes", Parse.length(3900)); ok("clock", "7:05 AM", Parse.clock(java.time.LocalTime.of(7, 5)));
        System.out.println("parse: " + (n - bad) + " of " + n + " right");
        if (bad > 0) System.exit(1);
    }
}
