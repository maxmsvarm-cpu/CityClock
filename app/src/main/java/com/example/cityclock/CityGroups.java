package com.example.cityclock;

import java.util.*;

/** Pure grouping logic: cities with the same returned HH:mm:ss are placed together. */
public final class CityGroups {
    private CityGroups() {}
    public static LinkedHashMap<String, List<City>> group(List<City> cities, Map<String, String> timeByZone) {
        Map<String, List<City>> buckets = new HashMap<>();
        for (City city : cities) {
            String time = timeByZone.get(city.zone);
            if (time == null || time.length() < 5) continue;
            String clock = time.length() >= 8 ? time.substring(0, 8) : time.substring(0, 5);
            buckets.computeIfAbsent(clock, k -> new ArrayList<>()).add(city);
        }
        List<String> keys = new ArrayList<>(buckets.keySet());
        keys.sort((a, b) -> b.compareTo(a)); // descending local clock time
        LinkedHashMap<String, List<City>> result = new LinkedHashMap<>();
        for (String key : keys) result.put(key, buckets.get(key));
        return result;
    }
}
