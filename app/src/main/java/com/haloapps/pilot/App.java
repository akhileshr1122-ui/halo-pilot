package com.haloapps.pilot;

/** Which app this is: Halo Pilot by itself, or Halo Bot, which has Halo Pilot in it. */
final class App { static final boolean BOT = BuildConfig.BOT; static final String NAME = BuildConfig.BOT ? "Halo Bot" : "Halo Pilot"; private App() { } }
