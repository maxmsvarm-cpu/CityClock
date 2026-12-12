package com.example.cityclock;

import org.junit.Test;
import static org.junit.Assert.*;
import java.util.*;

public class CityGroupsTest {
    @Test public void citiesWithSameTimeAreGrouped() {
        List<City> cities = Arrays.asList(new City("Нью-Йорк","США","America/New_York"), new City("Вашингтон","США","America/New_York"), new City("Даллас","США","America/Chicago"));
        Map<String,String> times = new HashMap<>(); times.put("America/New_York","21:30:00"); times.put("America/Chicago","20:30:00");
        LinkedHashMap<String,List<City>> result = CityGroups.group(cities,times);
        assertEquals(2,result.size()); assertEquals(2,result.get("21:30:00").size()); assertEquals("Даллас",result.get("20:30:00").get(0).name);
    }
    @Test public void missingZonesAreSkippedAndSameClockTimeMerges() {
        List<City> cities = Arrays.asList(new City("Торонто","Канада","America/Toronto"), new City("Детройт","США","America/Detroit"), new City("Галифакс","Канада","America/Halifax"));
        Map<String,String> times = new HashMap<>(); times.put("America/Toronto","10:15:00"); times.put("America/Detroit","10:15:00");
        LinkedHashMap<String,List<City>> result = CityGroups.group(cities,times);
        assertEquals(1,result.size()); assertEquals(2,result.get("10:15:00").size());
    }
}
