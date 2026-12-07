package com.pixeltv.tv;

import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameRules;
import net.minecraft.world.WorldProperties;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.level.ServerWorldProperties;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Reads the real Minecraft weather at the TV for the Weather app.
 * <p>
 * The forecast isn't made up: Minecraft keeps countdown timers for when rain and thunder next
 * switch on or off. Rain and clear spells always last at least half a Minecraft day, so within
 * the next six in-game hours the weather changes at most once — which makes the forecast exact
 * unless someone uses /weather or turns off doWeatherCycle.
 */
public final class WorldWeather {
    private static final int HOURS = 6;

    public static WeatherInfo read(ServerWorld world, BlockPos pos, long nowMs) {
        boolean raining = world.isRaining();
        boolean thundering = world.isThundering();
        RegistryEntry<Biome> biomeEntry = world.getBiome(pos);
        Biome biome = biomeEntry.value();
        Biome.Precipitation precip = biome.getPrecipitation(pos);

        long timeOfDay = world.getTimeOfDay();
        long day = Math.floorDiv(timeOfDay, 24000L) + 1;
        long tod = Math.floorMod(timeOfDay, 24000L);
        boolean daylightCycle = world.getGameRules().getBoolean(GameRules.DO_DAYLIGHT_CYCLE);
        boolean weatherCycle = world.getGameRules().getBoolean(GameRules.DO_WEATHER_CYCLE);

        int clearTime = 0, rainTime = 0, thunderTime = 0;
        WorldProperties props = world.getLevelProperties();
        if (props instanceof ServerWorldProperties swp) {
            clearTime = swp.getClearWeatherTime();
            rainTime = swp.getRainTime();
            thunderTime = swp.getThunderTime();
        }

        String now = condition(raining, thundering, precip);
        List<String> forecast = new ArrayList<>();
        for (int h = 1; h <= HOURS; h++) {
            int t = h * 1000;
            boolean r = raining, th = thundering;
            if (weatherCycle) {
                if (clearTime > 0) {
                    r = false;
                    th = false;
                } else {
                    if (rainTime > 0 && t >= rainTime) r = !raining;
                    if (thunderTime > 0 && t >= thunderTime) th = !thundering;
                }
            }
            forecast.add(condition(r, th, precip));
        }

        String next;
        if (!weatherCycle) {
            next = "The weather is frozen in this world (doWeatherCycle is off).";
        } else if (clearTime > 0) {
            next = "Clear skies for at least " + duration(clearTime) + ".";
        } else if (raining) {
            String what = precip == Biome.Precipitation.SNOW ? "Snow" : precip == Biome.Precipitation.NONE ? "The storm" : "Rain";
            next = what + " stops in about " + duration(rainTime) + ".";
            if (thundering) next = "Thunderstorm. " + next;
        } else {
            String what = precip == Biome.Precipitation.SNOW ? "Snow" : precip == Biome.Precipitation.NONE ? "A dry spell (no rain here)" : "Rain";
            next = what + " starts in about " + duration(rainTime) + ".";
        }

        String biomeName = biomeEntry.getKey().map(k -> pretty(k.getValue().getPath())).orElse("Unknown");
        int tempC = temperature(biome.getTemperature(), tod, raining && precip != Biome.Precipitation.NONE);
        return new WeatherInfo(now, tod, day, daylightCycle, world.getMoonPhase(), biomeName, tempC,
                weatherCycle, next, forecast, nowMs);
    }

    private static String condition(boolean raining, boolean thundering, Biome.Precipitation precip) {
        if (!raining) return "clear";
        if (precip == Biome.Precipitation.NONE) return "dry";
        if (thundering) return "thunder";
        return precip == Biome.Precipitation.SNOW ? "snow" : "rain";
    }

    /** Ticks → "3 min" / "1 h 20 min" of real time, plus the in-game equivalent. */
    private static String duration(int ticks) {
        int minutes = Math.max(1, Math.round(ticks / 20f / 60f));
        String real = minutes >= 60 ? (minutes / 60) + " h " + (minutes % 60) + " min" : minutes + " min";
        int gameHours = Math.round(ticks / 1000f);
        return real + (gameHours >= 1 ? " (" + gameHours + " in-game hour" + (gameHours == 1 ? "" : "s") + ")" : "");
    }

    /** Biome temperature (0.0 snowy … 0.8 plains … 2.0 desert) → a believable °C, cooler at night and in rain. */
    private static int temperature(float biomeTemp, long tod, boolean wet) {
        double c = biomeTemp <= 1.0 ? (biomeTemp - 0.15) * 30.0 : 25.5 + (biomeTemp - 1.0) * 15.0;
        boolean night = tod >= 13000 && tod < 23000;
        if (night) c -= 5;
        if (wet) c -= 3;
        return (int) Math.round(c);
    }

    private static String pretty(String id) {
        StringBuilder sb = new StringBuilder();
        for (String part : id.split("_")) {
            if (part.isEmpty()) continue;
            if (!sb.isEmpty()) sb.append(' ');
            sb.append(part.substring(0, 1).toUpperCase(Locale.ROOT)).append(part.substring(1));
        }
        return sb.toString();
    }

    private WorldWeather() { }
}
