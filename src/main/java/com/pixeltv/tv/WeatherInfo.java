package com.pixeltv.tv;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.nbt.NbtCompound;

import java.util.ArrayList;
import java.util.List;

/**
 * A snapshot of the Minecraft world's weather at the TV, taken by the server while the Weather
 * app is open. Conditions are "clear", "rain", "thunder", "snow" or "dry" (it's raining in the
 * world but this biome never gets rain).
 *
 * @param forecast condition for each of the next in-game hours (1 hour = 1000 ticks)
 */
public record WeatherInfo(String condition, long timeOfDay, long day, boolean daylightCycle, int moonPhase,
                          String biome, int tempC, boolean weatherCycle, String nextChange,
                          List<String> forecast, long capturedAtMs) {

    public static final String[] MOON = {"Full moon", "Waning gibbous", "Last quarter", "Waning crescent",
            "New moon", "Waxing crescent", "First quarter", "Waxing gibbous"};

    public NbtCompound toNbt() {
        NbtCompound n = new NbtCompound();
        n.putString("c", condition);
        n.putLong("t", timeOfDay);
        n.putLong("d", day);
        n.putBoolean("dc", daylightCycle);
        n.putInt("m", moonPhase);
        n.putString("b", biome);
        n.putInt("temp", tempC);
        n.putBoolean("wc", weatherCycle);
        n.putString("n", nextChange);
        n.putString("f", String.join(",", forecast));
        n.putLong("at", capturedAtMs);
        return n;
    }

    public static WeatherInfo fromNbt(NbtCompound n) {
        String f = n.getString("f");
        List<String> forecast = f.isEmpty() ? new ArrayList<>() : new ArrayList<>(List.of(f.split(",")));
        return new WeatherInfo(n.getString("c"), n.getLong("t"), n.getLong("d"), n.getBoolean("dc"), n.getInt("m"),
                n.getString("b"), n.getInt("temp"), n.getBoolean("wc"), n.getString("n"), forecast, n.getLong("at"));
    }

    public JsonObject toJson() {
        JsonObject o = new JsonObject();
        o.addProperty("condition", condition);
        o.addProperty("timeOfDay", timeOfDay);
        o.addProperty("day", day);
        o.addProperty("daylightCycle", daylightCycle);
        o.addProperty("moonPhase", moonPhase);
        o.addProperty("moon", MOON[Math.floorMod(moonPhase, 8)]);
        o.addProperty("biome", biome);
        o.addProperty("tempC", tempC);
        o.addProperty("tempF", Math.round(tempC * 9 / 5f + 32));
        o.addProperty("weatherCycle", weatherCycle);
        o.addProperty("nextChange", nextChange);
        JsonArray fc = new JsonArray();
        for (String c : forecast) fc.add(c);
        o.add("forecast", fc);
        o.addProperty("capturedAt", capturedAtMs);
        return o;
    }
}
