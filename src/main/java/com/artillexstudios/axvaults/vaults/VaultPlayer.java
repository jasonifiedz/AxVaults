package com.artillexstudios.axvaults.vaults;

import com.artillexstudios.axvaults.AxVaults;
import com.artillexstudios.axvaults.utils.PermissionUtils;
import com.artillexstudios.axvaults.utils.ThreadUtils;
import com.artillexstudios.axvaults.utils.VaultUtils;
import org.bukkit.Bukkit;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

import static com.artillexstudios.axvaults.AxVaults.CONFIG;

public class VaultPlayer {
    private final UUID uuid;
    private final ConcurrentHashMap<Integer, Vault> vaultMap = new ConcurrentHashMap<>();
    private volatile boolean loaded = false;
    private volatile boolean loading = false;

    public VaultPlayer(UUID uuid) {
        this.uuid = uuid;
    }

    public UUID getUUID() {
        return uuid;
    }

    public boolean isLoaded() {
        return loaded;
    }

    public synchronized void load() {
        if (loaded || loading) return;
        loading = true;
        try {
            AxVaults.getDatabase().loadVaults(this);
        } catch (RuntimeException ex) {
            loading = false;
            throw ex;
        }
        // Defer the loaded flag flip via runSync. SQLite.loadVaults queues vault
        // constructions through ThreadUtils.runSync, and the main-thread runSync
        // queue is FIFO — so this flip is guaranteed to run after every queued
        // `new Vault(...)` task has populated vaultMap. MySQL.loadVaults builds
        // vaults synchronously on the loader thread, so by the time this flip
        // runs (next tick) those vaults are also in vaultMap. Either way,
        // isLoaded() == true now implies vaultMap is fully populated.
        ThreadUtils.runSync(() -> {
            loaded = true;
            loading = false;
        });
    }

    public void load(CompletableFuture<VaultPlayer> cf) {
        load();
        ThreadUtils.runSync(() -> cf.complete(this));
    }

    public ConcurrentHashMap<Integer, Vault> getVaultMap() {
        return vaultMap;
    }

    @Nullable
    public Vault getVault(int num) {
        Player player = Bukkit.getPlayer(uuid);
        if (player != null) {
            if (!PermissionUtils.hasPermission(player, num)) return null;
            if (!vaultMap.containsKey(num)) return addVault(new Vault(this, num, null, null));
        }
        if (!vaultMap.containsKey(num)) return null;
        return vaultMap.get(num);
    }

    @NotNull
    public Vault addVault(@NotNull Vault vault) {
        if (vaultMap.containsKey(vault.getId())) return vaultMap.get(vault.getId());
        vaultMap.put(vault.getId(), vault);
        return vault;
    }

    @Nullable
    public Vault removeVault(@NotNull Vault vault) {
        return vaultMap.remove(vault.getId());
    }

    public int getRows() {
        final Player player = Bukkit.getPlayer(uuid);
        int def = CONFIG.getInt("vault-storage-rows", 6);
        if (player == null) return def;
        for (int i = 6; i >= 1; i--) {
            if (player.hasPermission("axvaults.rows." + i)) return i;
        }
        return def;
    }

    public void save() {
        AxVaults.getThreadedQueue().submit(() -> {
            for (Vault vault : vaultMap.values()) {
                VaultUtils.save(vault);
            }
        });

        for (Vault vault : vaultMap.values()) {
            close(vault.getStorage());
        }
    }

    private void close(@NotNull Inventory inventory) {
        final List<HumanEntity> viewers = new ArrayList<>(inventory.getViewers());
        final Iterator<HumanEntity> viewerIterator = viewers.iterator();

        while (viewerIterator.hasNext()) {
            viewerIterator.next().closeInventory();
            viewerIterator.remove();
        }
    }

    @Override
    public String toString() {
        return "VaultPlayer{" +
                "uuid=" + uuid +
                ", vaultMap=" + vaultMap.size() +
                ", loaded=" + loaded +
                '}';
    }
}
