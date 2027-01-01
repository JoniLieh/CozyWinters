package dev.cozywinter.hook;

import org.bukkit.Location;

/**
 * Abstraction over optional region protection plugins (e.g. WorldGuard).
 * Uses a zero-overhead ALLOW_ALL singleton when no region plugin is installed.
 */
public interface RegionGuard {

    RegionGuard ALLOW_ALL = new RegionGuard() {
        @Override
        public boolean isSnowAllowed(Location loc) {
            return true;
        }

        @Override
        public boolean isIceAllowed(Location loc) {
            return true;
        }

        @Override
        public boolean isExtrasAllowed(Location loc) {
            return true;
        }

        @Override
        public boolean isWildlifeAllowed(Location loc) {
            return true;
        }
    };

    boolean isSnowAllowed(Location loc);

    boolean isIceAllowed(Location loc);

    boolean isExtrasAllowed(Location loc);

    boolean isWildlifeAllowed(Location loc);
}
