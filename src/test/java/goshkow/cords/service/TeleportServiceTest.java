package goshkow.cords.service;

import goshkow.cords.CordsPlugin;
import goshkow.cords.integration.VaultBridge;
import goshkow.cords.model.CordEntry;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.mockito.MockedStatic;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.logging.Logger;

import static org.bukkit.event.player.PlayerTeleportEvent.TeleportCause.PLUGIN;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TeleportServiceTest {
    private final UUID id = UUID.randomUUID();
    private final Player player = mock(Player.class);
    private final Location target = mock(Location.class);
    private final CordEntry entry = new CordEntry(id, target, "home");
    private final Economy economy = mock(Economy.class);
    private final Logger logger = mock(Logger.class);
    private final List<Consumer<BukkitTask>> timers = new ArrayList<>();
    private final MockedStatic<CordsPlugin> settings = mockStatic(CordsPlugin.class);
    private final MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class);
    private final MockedStatic<LanguagePack> messages = mockStatic(LanguagePack.class);
    private final MockedStatic<VaultBridge> vault = mockStatic(VaultBridge.class, CALLS_REAL_METHODS);

    @BeforeEach
    void setup() {
        CordsPlugin plugin = mock(CordsPlugin.class);
        settings.when(CordsPlugin::getInstance).thenReturn(plugin);
        settings.when(CordsPlugin::getPrefix).thenReturn("");
        YamlConfiguration config = new YamlConfiguration();
        config.set("teleport.action_type", "message");
        when(plugin.getConfig()).thenReturn(config);
        when(plugin.getLogger()).thenReturn(logger);
        messages.when(() -> LanguagePack.translate(anyString())).thenAnswer(invocation -> invocation.getArgument(0));
        when(player.getUniqueId()).thenReturn(id);
        when(player.getName()).thenReturn("Player");
        when(player.isOnline()).thenReturn(true);
        when(player.hasPermission("cords.teleport.owned")).thenReturn(true);
        when(target.isWorldLoaded()).thenReturn(true);
        when(target.clone()).thenReturn(target);

        BukkitScheduler scheduler = mock(BukkitScheduler.class);
        bukkit.when(Bukkit::getScheduler).thenReturn(scheduler);
        doAnswer(invocation -> {
            timers.add(invocation.getArgument(1));
            return null;
        }).when(scheduler).runTaskTimer(eq(plugin), ArgumentMatchers.<Consumer<BukkitTask>>any(), eq(0L), eq(20L));
    }

    @AfterEach
    void teardown() {
        TeleportService.cancelTeleport(id);
        vault.close();
        messages.close();
        bukkit.close();
        settings.close();
    }

    private void enableVault() {
        settings.when(CordsPlugin::isVaultHooked).thenReturn(true);
        vault.when(VaultBridge::economy).thenReturn(economy);
        vault.when(() -> VaultBridge.hasRequiredBalance(player)).thenReturn(true);
    }

    private static EconomyResponse debit() {
        // Providers may round the configured charge. Refund what was actually taken.
        return new EconomyResponse(4.75, 20, EconomyResponse.ResponseType.SUCCESS, "");
    }

    private void completeCountdown() {
        TeleportService.teleport(player, entry);
        BukkitTask task = mock(BukkitTask.class);
        Consumer<BukkitTask> timer = timers.getLast();
        for (int i = 0; i < 6; i++) {
            timer.accept(task);
        }
        verify(task).cancel();
    }

    private void assertCanRetry() {
        assertFalse(TeleportService.isTeleporting(id));
        assertFalse(TeleportService.hasRecentlyTeleported(id));
        assertFalse(TeleportService.consumeIgnoreFlag(id));
        verify(player, never()).sendMessage(startsWith("messages.teleported"));
        verify(player, never()).setRotation(anyFloat(), anyFloat());
        TeleportService.teleport(player, entry);
        assertTrue(TeleportService.isTeleporting(id));
        assertEquals(2, timers.size());
    }

    @Test
    void cancelledEventRefundsTheActualDebitAndAllowsImmediateRetry() {
        enableVault();
        when(economy.withdrawPlayer(player, 5)).thenReturn(debit());
        when(economy.depositPlayer(player, 4.75)).thenReturn(debit());
        when(player.teleport(target, PLUGIN)).thenAnswer(invocation -> {
            TeleportService.cancelTeleport(id); // CordsPlugin.onPlayerTeleport
            return false;
        });
        completeCountdown();
        verify(economy).depositPlayer(player, 4.75);
        verify(player).sendMessage("messages.teleport_failed");
        assertCanRetry();
    }

    @Test
    void missingWorldDoesNotChargeOrTeleport() {
        enableVault();
        when(target.isWorldLoaded()).thenReturn(false);
        completeCountdown();
        verifyNoInteractions(economy);
        verify(player, never()).teleport(target, PLUGIN);
        assertCanRetry();
    }

    @Test
    void failedDebitLeavesThePlayerInPlace() {
        enableVault();
        when(economy.withdrawPlayer(player, 5)).thenReturn(
                new EconomyResponse(0, 0, EconomyResponse.ResponseType.FAILURE, "denied"));
        completeCountdown();
        verify(player).sendMessage("integrations.vault.transaction_faileddenied");
        verify(economy, never()).depositPlayer(eq(player), anyDouble());
        verify(player, never()).teleport(target, PLUGIN);
        assertCanRetry();
    }

    @Test
    void providerExceptionsReleaseTheCountdown() {
        enableVault();
        when(economy.withdrawPlayer(player, 5)).thenThrow(new IllegalStateException("unavailable"));
        completeCountdown();
        verify(player, never()).teleport(target, PLUGIN);
        assertCanRetry();
    }

    @Test
    void teleportExceptionAndFailedRefundNotifyBothAdminAndPlayer() {
        enableVault();
        when(economy.withdrawPlayer(player, 5)).thenReturn(debit());
        when(player.teleport(target, PLUGIN)).thenThrow(new IllegalArgumentException("bad target"));
        when(economy.depositPlayer(player, 4.75)).thenReturn(
                new EconomyResponse(0, 0, EconomyResponse.ResponseType.FAILURE, "offline"));
        completeCountdown();
        verify(logger).severe(contains(id + " (4.75)"));
        verify(player).sendMessage("integrations.vault.refund_failed");
        assertCanRetry();
    }

    @Test
    void staleTimerCannotFinishOrRemoveANewerCountdown() {
        TeleportService.teleport(player, entry);
        TeleportService.cancelTeleport(id);
        TeleportService.teleport(player, entry);
        BukkitTask oldTask = mock(BukkitTask.class);
        timers.getFirst().accept(oldTask);
        verify(oldTask).cancel();
        verify(player, never()).teleport(target, PLUGIN);
        assertTrue(TeleportService.isTeleporting(id));
    }

    @Test
    void paidSuccessChargesOnceAndStartsCooldown() {
        enableVault();
        when(economy.withdrawPlayer(player, 5)).thenReturn(debit());
        when(player.teleport(target, PLUGIN)).thenReturn(true);
        completeCountdown();
        verify(economy).withdrawPlayer(player, 5);
        verify(economy, never()).depositPlayer(eq(player), anyDouble());
        verify(player).sendMessage("messages.teleported integrations.vault.charged");
        TeleportService.teleport(player, entry);
        verify(player).sendMessage("messages.cooldown");
        assertFalse(TeleportService.isTeleporting(id));
    }

    @Test
    void freeSuccessDoesNotTouchVault() {
        when(player.teleport(target, PLUGIN)).thenReturn(true);
        completeCountdown();
        verify(player).sendMessage("messages.teleported");
        vault.verifyNoInteractions();
        assertFalse(TeleportService.isTeleporting(id));
    }
}
