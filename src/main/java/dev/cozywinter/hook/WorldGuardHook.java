package dev.cozywinter.hook;

import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldguard.LocalPlayer;
import com.sk89q.worldguard.WorldGuard;
import com.sk89q.worldguard.protection.flags.Flag;
import com.sk89q.worldguard.protection.flags.Flags;
import com.sk89q.worldguard.protection.flags.StateFlag;
import com.sk89q.worldguard.protection.flags.registry.FlagConflictException;
import com.sk89q.worldguard.protection.flags.registry.FlagRegistry;
import com.sk89q.worldguard.protection.regions.RegionContainer;
import com.sk89q.worldguard.protection.regions.RegionQuery;
import org.bukkit.Location;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Optional WorldGuard integration.
 * <p>
 * Custom flags (all default ALLOW):
 * - cozywinters-snow: controls snow layers & roof icicles (also respects built-in snow-fall flag)
 * - cozywinters-extras: controls cozy particles, campfire aura, sounds & fireworks
 * - cozywinters-wildlife: controls extra winter wildlife spawns (snow foxes & polar bears)
 * <p>
 * Ice freezing checks both cozywinters-snow and WorldGuard's built-in ice-form flag.
 * Uses {@code queryState(...) != State.DENY} so unset flags or worlds without regions always allow.
 */
public final class WorldGuardHook implements RegionGuard {

    private StateFlag snowFlag;
    private StateFlag extrasFlag;
    private StateFlag wildlifeFlag;

    /**
     * MUST be called during JavaPlugin#onLoad() before WorldGuard locks its FlagRegistry.
     */
    public static RegionGuard registerInOnLoad(JavaPlugin plugin) {
        WorldGuardHook hook = new WorldGuardHook();
        hook.registerFlags(plugin);
        return hook;
    }

    private void registerFlags(JavaPlugin plugin) {
        FlagRegistry registry = WorldGuard.getInstance().getFlagRegistry();
        this.snowFlag = registerStateFlag(plugin, registry, "cozywinters-snow", true);
        this.extrasFlag = registerStateFlag(plugin, registry, "cozywinters-extras", true);
        this.wildlifeFlag = registerStateFlag(plugin, registry, "cozywinters-wildlife", true);
    }

    private static StateFlag registerStateFlag(JavaPlugin plugin, FlagRegistry registry, String name, boolean def) {
        try {
            StateFlag flag = new StateFlag(name, def);
            registry.register(flag);
            return flag;
        } catch (FlagConflictException ex) {
            Flag<?> existing = registry.get(name);
            if (existing instanceof StateFlag stateFlag) {
                return stateFlag;
            }
            plugin.getLogger().warning("WorldGuard flag conflict for '" + name + "' (non-StateFlag already registered).");
            return null;
        }
    }

    @Override
    public boolean isSnowAllowed(Location loc) {
        if (loc == null || loc.getWorld() == null) {
            return true;
        }
        RegionQuery query = createQuery();
        if (query == null) {
            return true;
        }
        com.sk89q.worldedit.util.Location weLoc = BukkitAdapter.adapt(loc);
        StateFlag.State state = (snowFlag != null)
                ? query.queryState(weLoc, (LocalPlayer) null, snowFlag, Flags.SNOW_FALL)
                : query.queryState(weLoc, (LocalPlayer) null, Flags.SNOW_FALL);
        return state != StateFlag.State.DENY;
    }

    @Override
    public boolean isIceAllowed(Location loc) {
        if (loc == null || loc.getWorld() == null) {
            return true;
        }
        RegionQuery query = createQuery();
        if (query == null) {
            return true;
        }
        com.sk89q.worldedit.util.Location weLoc = BukkitAdapter.adapt(loc);
        StateFlag.State state = (snowFlag != null)
                ? query.queryState(weLoc, (LocalPlayer) null, snowFlag, Flags.ICE_FORM)
                : query.queryState(weLoc, (LocalPlayer) null, Flags.ICE_FORM);
        return state != StateFlag.State.DENY;
    }

    @Override
    public boolean isExtrasAllowed(Location loc) {
        if (extrasFlag == null || loc == null || loc.getWorld() == null) {
            return true;
        }
        RegionQuery query = createQuery();
        if (query == null) {
            return true;
        }
        return query.queryState(BukkitAdapter.adapt(loc), (LocalPlayer) null, extrasFlag) != StateFlag.State.DENY;
    }

    @Override
    public boolean isWildlifeAllowed(Location loc) {
        if (wildlifeFlag == null || loc == null || loc.getWorld() == null) {
            return true;
        }
        RegionQuery query = createQuery();
        if (query == null) {
            return true;
        }
        return query.queryState(BukkitAdapter.adapt(loc), (LocalPlayer) null, wildlifeFlag) != StateFlag.State.DENY;
    }

    private static RegionQuery createQuery() {
        RegionContainer container = WorldGuard.getInstance().getPlatform().getRegionContainer();
        return container != null ? container.createQuery() : null;
    }
}
