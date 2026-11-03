package es.rodri.launcher;

import java.util.Calendar;
import java.util.TimeZone;

/**
 * Salida y puesta de sol calculadas en la propia TV (algoritmo del "Almanac for Computers", 1990,
 * error de un par de minutos). Así el tema automático no necesita pedir nada a internet.
 */
final class SunCalc {
    private static final double ZENITH = 90.833; // oficial: centro del sol + refracción

    /** Hora local (en horas decimales) de salida [0] y puesta [1], o null si ese día no sale o no se pone. */
    static double[] riseSet(Calendar day, double lat, double lon) {
        Double rise = time(day, lat, lon, true), set = time(day, lat, lon, false);
        if (rise == null || set == null) return null;
        return new double[] { rise, set };
    }

    private static Double time(Calendar day, double lat, double lon, boolean rising) {
        int n = day.get(Calendar.DAY_OF_YEAR);
        double lngHour = lon / 15.0;
        double t = n + ((rising ? 6 : 18) - lngHour) / 24.0;
        double m = 0.9856 * t - 3.289;
        double l = norm360(m + 1.916 * sin(m) + 0.020 * sin(2 * m) + 282.634);
        double ra = norm360(Math.toDegrees(Math.atan(0.91764 * tan(l))));
        ra = (ra + (Math.floor(l / 90) * 90 - Math.floor(ra / 90) * 90)) / 15.0;
        double sinDec = 0.39782 * sin(l), cosDec = Math.cos(Math.asin(sinDec));
        double cosH = (cos(ZENITH) - sinDec * sin(lat)) / (cosDec * cos(lat));
        if (cosH > 1 || cosH < -1) return null;
        double h = (rising ? 360 - Math.toDegrees(Math.acos(cosH)) : Math.toDegrees(Math.acos(cosH))) / 15.0;
        double ut = h + ra - 0.06571 * t - 6.622 - lngHour;
        TimeZone tz = day.getTimeZone();
        double offset = tz.getOffset(day.getTimeInMillis()) / 3_600_000.0;
        return ((ut + offset) % 24 + 24) % 24;
    }

    private static double sin(double d) { return Math.sin(Math.toRadians(d)); }
    private static double cos(double d) { return Math.cos(Math.toRadians(d)); }
    private static double tan(double d) { return Math.tan(Math.toRadians(d)); }
    private static double norm360(double d) { return ((d % 360) + 360) % 360; }

    private SunCalc() {}
}
