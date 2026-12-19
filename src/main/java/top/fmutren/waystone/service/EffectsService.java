package top.fmutren.waystone.service;

import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.entity.Player;

public final class EffectsService {

    /**
     * 解锁/激活普通传送石碑时播放。原版 Waystones 激活音效为 PLAYER_LEVELUP（SoundSource.BLOCKS, 0.2, 1.0）。
     */
    public void unlock(Player player, Location stoneLocation) {
        player.playSound(stoneLocation, Sound.ENTITY_PLAYER_LEVELUP, SoundCategory.BLOCKS, 0.8f, 1.0f);
        Location center = stoneLocation.clone().add(0.5, 1.0, 0.5);
        player.getWorld().spawnParticle(Particle.END_ROD, center, 24, 0.35, 0.7, 0.35, 0.02);
        player.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, center, 12, 0.35, 0.6, 0.35, 0.02);
    }

    public void teleportDepart(Player player, Location location) {
        Location center = location.clone().add(0, 1.0, 0);
        player.playSound(location, Sound.ENTITY_ENDERMAN_TELEPORT, SoundCategory.PLAYERS, 0.8f, 1.0f);
        player.getWorld().spawnParticle(Particle.PORTAL, center, 40, 0.4, 0.8, 0.4, 0.1);
        player.getWorld().spawnParticle(Particle.REVERSE_PORTAL, center, 12, 0.3, 0.6, 0.3, 0.05);
    }

    public void teleportArrive(Player player, Location location) {
        Location center = location.clone().add(0, 1.0, 0);
        player.playSound(location, Sound.ENTITY_ENDERMAN_TELEPORT, SoundCategory.PLAYERS, 0.9f, 1.3f);
        player.getWorld().spawnParticle(Particle.PORTAL, center, 40, 0.4, 0.8, 0.4, 0.1);
        player.getWorld().spawnParticle(Particle.END_ROD, center, 16, 0.3, 0.6, 0.3, 0.02);
    }
}
