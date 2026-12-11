package fr.peran.corolla;

final class TripMeter {
    private Integer previousSpeed;
    private Double previousFuelRate;
    private long previousAt;
    private double distanceKm;
    private double fuelLitres;

    void add(Integer speed, Double fuelRate, long timestamp) {
        long delta = timestamp - previousAt;
        if (previousSpeed != null && previousFuelRate != null && speed != null && fuelRate != null
                && delta > 0 && delta <= 4500) {
            double hours = delta / 3600000.0;
            distanceKm += (previousSpeed + speed) * 0.5 * hours;
            fuelLitres += (previousFuelRate + fuelRate) * 0.5 * hours;
        }
        previousSpeed = speed;
        previousFuelRate = fuelRate;
        previousAt = timestamp;
    }

    Double average() {
        return distanceKm >= 0.1 ? 100 * fuelLitres / distanceKm : null;
    }

    void interrupt() {
        previousAt = 0;
        previousSpeed = null;
        previousFuelRate = null;
    }

    void reset() {
        interrupt();
        distanceKm = 0;
        fuelLitres = 0;
    }
}
