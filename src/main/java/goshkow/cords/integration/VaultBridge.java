package goshkow.cords.integration;

import goshkow.cords.CordsPlugin;
import goshkow.cords.service.LanguagePack;
import goshkow.cords.util.CordLogger;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.RegisteredServiceProvider;

import java.util.OptionalDouble;
import java.util.function.BooleanSupplier;
import java.util.logging.Level;

public final class VaultBridge {
    private static Economy economy;
    private final CordLogger logger = new CordLogger("PointCoordinates / Vault");

    public void hook() {
        if (Bukkit.getPluginManager().getPlugin("Vault") == null) {
            return;
        }

        RegisteredServiceProvider<Economy> registration = Bukkit.getServicesManager().getRegistration(Economy.class);
        if (registration == null) {
            return;
        }

        economy = registration.getProvider();
        if (economy != null) {
            CordsPlugin.setVaultHooked(true);
            logger.info("Vault detected. Economy charges are enabled.");
        }
    }

    public static Economy economy() {
        return economy;
    }

    public static boolean hasRequiredBalance(Player player) {
        if (economy == null) {
            return false;
        }
        double charge = CordsPlugin.getInstance().getConfig().getDouble("integrations.vault.charge_amount", 5.0);
        return economy.getBalance(player) >= charge;
    }

    public static OptionalDouble teleportWithCharge(Player player, BooleanSupplier teleport) {
        Economy provider = economy();
        double charge = CordsPlugin.getInstance().getConfig().getDouble("integrations.vault.charge_amount", 5.0);
        EconomyResponse debit = null;
        if (provider != null && Double.isFinite(charge) && charge >= 0.0) {
            try {
                debit = provider.withdrawPlayer(player, charge);
            } catch (RuntimeException exception) {
                CordsPlugin.getInstance().getLogger().log(Level.SEVERE,
                        "Vault withdrawal failed for " + player.getUniqueId() + " (" + charge + ")", exception);
            }
        }
        if (debit == null || !debit.transactionSuccess()) {
            String reason = debit == null || debit.errorMessage == null ? "" : debit.errorMessage;
            player.sendMessage(CordsPlugin.getPrefix() + LanguagePack.translate("integrations.vault.transaction_failed") + reason);
            return OptionalDouble.empty();
        }

        // Only the move decides whether to refund. A later sound or message failure must not undo payment.
        boolean moved = false;
        try {
            moved = teleport.getAsBoolean();
            return moved ? OptionalDouble.of(debit.amount) : OptionalDouble.empty();
        } finally {
            if (!moved && debit.amount > 0) {
                refund(provider, player, debit.amount);
            }
        }
    }

    private static void refund(Economy provider, Player player, double amount) {
        String context = "Vault refund failed for " + player.getUniqueId() + " (" + amount + ")";
        try {
            EconomyResponse refund = provider.depositPlayer(player, amount);
            if (refund != null && refund.transactionSuccess()) {
                return;
            }
            CordsPlugin.getInstance().getLogger().severe(context + ": " + (refund == null ? "no response" : refund.errorMessage));
        } catch (RuntimeException exception) {
            CordsPlugin.getInstance().getLogger().log(Level.SEVERE, context, exception);
        }
        player.sendMessage(CordsPlugin.getPrefix() + LanguagePack.translate("integrations.vault.refund_failed")
                .replace("${amount}", String.valueOf(amount)));
    }
}
