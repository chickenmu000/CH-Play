package com.ch.play;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.RegisteredServiceProvider;

/** Vault 경제 (없으면 골드는 안 써요) */
public final class Economy {

    private Object eco;

    public void hook() {
        eco = null;
        if (!Bukkit.getPluginManager().isPluginEnabled("Vault")) return;
        try {
            eco = V.get();
        } catch (Throwable t) {
            eco = null;
        }
    }

    public boolean ok() { return eco != null; }

    public double balance(Player p) {
        try {
            return eco == null ? 0 : V.balance(eco, p);
        } catch (Throwable t) {
            return 0;
        }
    }

    public boolean withdraw(Player p, double amount) {
        if (amount <= 0) return true;
        if (eco == null) return true;
        try {
            if (V.balance(eco, p) < amount) return false;
            V.withdraw(eco, p, amount);
            EconStats.record(false, amount);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public boolean deposit(Player p, double amount) {
        if (amount <= 0 || eco == null) return false;
        try {
            V.deposit(eco, p, amount);
            EconStats.record(true, amount);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 접속 안 한 사람에게도 */
    public boolean deposit(org.bukkit.OfflinePlayer p, double amount) {
        if (p instanceof Player on) return deposit(on, amount);
        if (amount <= 0 || eco == null) return false;
        try {
            V.depositOff(eco, p, amount);
            EconStats.record(true, amount);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static final class V {
        static Object get() {
            RegisteredServiceProvider<net.milkbowl.vault.economy.Economy> rsp =
                    Bukkit.getServicesManager().getRegistration(net.milkbowl.vault.economy.Economy.class);
            return rsp == null ? null : rsp.getProvider();
        }

        static double balance(Object e, Player p) {
            return ((net.milkbowl.vault.economy.Economy) e).getBalance(p);
        }

        static void deposit(Object e, Player p, double a) {
            ((net.milkbowl.vault.economy.Economy) e).depositPlayer(p, a);
        }

        static void depositOff(Object e, org.bukkit.OfflinePlayer p, double a) {
            ((net.milkbowl.vault.economy.Economy) e).depositPlayer(p, a);
        }

        static void withdraw(Object e, Player p, double a) {
            ((net.milkbowl.vault.economy.Economy) e).withdrawPlayer(p, a);
        }
    }
}
