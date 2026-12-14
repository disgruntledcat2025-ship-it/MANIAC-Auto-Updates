package com.maniacgamemod.social;

import com.maniacgamemod.ManiacGameMod;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

@Mod.EventBusSubscriber(modid = "maniacgamemod")
public final class ManiacSocialServerStore {
    private static final Object CACHE_LOCK = new Object();
    private static final Map<MinecraftServer, CacheEntry> CACHE = new WeakHashMap<>();

    private static final long SAVE_DELAY_MILLIS = 300L;
    private static final long MESSAGE_INTERVAL_NANOS = TimeUnit.SECONDS.toNanos(1);
    private static final ConcurrentMap<UUID, Long> LAST_MESSAGE_NANOS = new ConcurrentHashMap<>();
    private static final AtomicLong MESSAGE_ATTEMPTS = new AtomicLong();

    private static final ScheduledThreadPoolExecutor IO = createIoExecutor();

    private ManiacSocialServerStore() {
    }

    private static ScheduledThreadPoolExecutor createIoExecutor() {
        ThreadFactory factory = runnable -> {
            Thread thread = new Thread(runnable, "MANIAC-Social-Data-IO");
            thread.setDaemon(true);
            return thread;
        };
        ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(1, factory);
        executor.setRemoveOnCancelPolicy(true);
        executor.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
        return executor;
    }

    static CompoundTag load(MinecraftServer server) {
        if (server == null) {
            return new CompoundTag();
        }

        synchronized (CACHE_LOCK) {
            CacheEntry cached = CACHE.get(server);
            if (cached != null) {
                return cached.root;
            }

            Path file = dataFile(server);
            CompoundTag root = new CompoundTag();
            boolean loadFailed = false;

            if (file == null) {
                loadFailed = true;
                ManiacGameMod.LOGGER.error("Unable to resolve MANIAC SOCIAL data path; writes are disabled for this server.");
            } else if (!Files.notExists(file)) {
                try {
                    if (!Files.isRegularFile(file)) {
                        throw new IOException("MANIAC SOCIAL data path exists but is not a regular file: " + file);
                    }
                    root = NbtIo.readCompressed(file.toFile());
                    if (root == null) {
                        throw new IOException("MANIAC SOCIAL NBT reader returned null: " + file);
                    }
                } catch (IOException | RuntimeException exception) {
                    loadFailed = true;
                    backupUnreadableFile(file, exception);
                    ManiacGameMod.LOGGER.error(
                            "Unable to read MANIAC SOCIAL data. The original file is protected from overwrite; restore its .bak copy if needed.",
                            exception
                    );
                }
            }

            CacheEntry entry = new CacheEntry(root, loadFailed);
            CACHE.put(server, entry);
            return entry.root;
        }
    }

    static void save(MinecraftServer server, CompoundTag root) {
        if (server == null || root == null) {
            return;
        }

        Path file = dataFile(server);
        if (file == null) {
            ManiacGameMod.LOGGER.error("Unable to resolve MANIAC SOCIAL data path; refusing to save.");
            return;
        }

        synchronized (CACHE_LOCK) {
            CacheEntry entry = CACHE.get(server);
            if (entry == null) {
                entry = new CacheEntry(root, false);
                CACHE.put(server, entry);
            }

            if (entry.loadFailed) {
                if (!entry.refusalLogged) {
                    entry.refusalLogged = true;
                    ManiacGameMod.LOGGER.error(
                            "Refusing to overwrite unreadable MANIAC SOCIAL data. The in-memory fallback is not a valid replacement for the original file."
                    );
                }
                return;
            }

            entry.root = root;
            CompoundTag snapshot = root.copy();

            if (entry.pendingWrite != null) {
                entry.pendingWrite.cancel(false);
            }

            entry.pendingWrite = IO.schedule(
                    () -> writeAtomically(file, snapshot),
                    SAVE_DELAY_MILLIS,
                    TimeUnit.MILLISECONDS
            );
        }
    }

    static boolean allowMessage(UUID playerId) {
        if (playerId == null) {
            return false;
        }

        long now = System.nanoTime();
        boolean accepted = false;

        while (true) {
            Long previous = LAST_MESSAGE_NANOS.putIfAbsent(playerId, now);
            if (previous == null) {
                accepted = true;
                break;
            }
            if (now - previous < MESSAGE_INTERVAL_NANOS) {
                break;
            }
            if (LAST_MESSAGE_NANOS.replace(playerId, previous, now)) {
                accepted = true;
                break;
            }
        }

        if ((MESSAGE_ATTEMPTS.incrementAndGet() & 255L) == 0L) {
            long cutoff = now - TimeUnit.MINUTES.toNanos(10);
            LAST_MESSAGE_NANOS.forEach((id, timestamp) -> {
                if (now - timestamp > TimeUnit.MINUTES.toNanos(10)) {
                    LAST_MESSAGE_NANOS.remove(id, timestamp);
                }
            });
        }

        return accepted;
    }

    @SubscribeEvent
    public static void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event != null && event.getEntity() != null) {
            LAST_MESSAGE_NANOS.remove(event.getEntity().getUUID());
        }
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        if (event != null) {
            flush(event.getServer());
        }
    }

    private static void flush(MinecraftServer server) {
        if (server == null) {
            return;
        }

        Future<?> finalWrite = null;
        CacheEntry entry;
        synchronized (CACHE_LOCK) {
            entry = CACHE.get(server);
            if (entry == null) {
                return;
            }

            if (!entry.loadFailed) {
                Path file = dataFile(server);
                if (file != null) {
                    if (entry.pendingWrite != null) {
                        entry.pendingWrite.cancel(false);
                    }
                    CompoundTag snapshot = entry.root.copy();
                    finalWrite = IO.submit(() -> writeAtomically(file, snapshot));
                }
            }
        }

        if (finalWrite != null) {
            try {
                finalWrite.get(15, TimeUnit.SECONDS);
            } catch (Exception exception) {
                ManiacGameMod.LOGGER.error("Unable to flush MANIAC SOCIAL data during server shutdown.", exception);
            }
        }

        synchronized (CACHE_LOCK) {
            if (CACHE.get(server) == entry) {
                CACHE.remove(server);
            }
        }
    }

    private static Path dataFile(MinecraftServer server) {
        try {
            return server.getWorldPath(LevelResource.ROOT)
                    .resolve("data")
                    .resolve("maniac_social_servers.dat");
        } catch (RuntimeException exception) {
            ManiacGameMod.LOGGER.error("Unable to resolve MANIAC SOCIAL data file.", exception);
            return null;
        }
    }

    private static void backupUnreadableFile(Path file, Exception readFailure) {
        try {
            if (!Files.exists(file)) {
                return;
            }
            Path backup = file.resolveSibling(file.getFileName().toString() + ".bak");
            Files.copy(file, backup, StandardCopyOption.REPLACE_EXISTING);
            ManiacGameMod.LOGGER.warn("Copied unreadable MANIAC SOCIAL data to {}", backup);
        } catch (IOException | RuntimeException backupFailure) {
            backupFailure.addSuppressed(readFailure);
            ManiacGameMod.LOGGER.error("Unable to create MANIAC SOCIAL .bak backup.", backupFailure);
        }
    }

    private static void writeAtomically(Path file, CompoundTag snapshot) {
        Path temporary = null;
        try {
            Path parent = file.getParent();
            if (parent == null) {
                throw new IOException("MANIAC SOCIAL data file has no parent directory: " + file);
            }
            Files.createDirectories(parent);
            temporary = Files.createTempFile(
                    parent,
                    file.getFileName().toString() + ".",
                    ".tmp"
            );

            NbtIo.writeCompressed(snapshot, temporary.toFile());

            try {
                Files.move(
                        temporary,
                        file,
                        StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING
                );
                temporary = null;
            } catch (AtomicMoveNotSupportedException exception) {
                throw new IOException(
                        "Atomic replacement is not supported for MANIAC SOCIAL data; original file was left untouched.",
                        exception
                );
            }
        } catch (IOException | RuntimeException exception) {
            ManiacGameMod.LOGGER.error(
                    "Unable to atomically save MANIAC SOCIAL data. The previous data file remains untouched.",
                    exception
            );
        } finally {
            if (temporary != null) {
                try {
                    Files.deleteIfExists(temporary);
                } catch (IOException | RuntimeException exception) {
                    ManiacGameMod.LOGGER.warn("Unable to remove temporary MANIAC SOCIAL data file {}.", temporary, exception);
                }
            }
        }
    }

    private static final class CacheEntry {
        private CompoundTag root;
        private final boolean loadFailed;
        private boolean refusalLogged;
        private ScheduledFuture<?> pendingWrite;

        private CacheEntry(CompoundTag root, boolean loadFailed) {
            this.root = root;
            this.loadFailed = loadFailed;
        }
    }
}
