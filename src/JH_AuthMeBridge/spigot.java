package JH_AuthMeBridge;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.plugin.messaging.PluginMessageListener;
import org.bukkit.scheduler.BukkitRunnable;

import fr.xephi.authme.events.LoginEvent;

public class spigot extends JavaPlugin implements Listener, PluginMessageListener {

    private static final String CHANNEL = "BungeeCord";
    private static final String SUBCHANNEL = "JH_AuthMeBridge";
    private static final String ACTION_AUTH = "AUTH";
    private static final String ACTION_FORCE_LOGIN = "FORCE_LOGIN";

    private final Set<String> logados = new HashSet<String>();
    private final Set<String> forceLoginPending = new HashSet<String>();
    private boolean debug;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        reloadConfig();
        if (!getConfig().contains("Debug")) {
            getConfig().set("Debug", true);
            saveConfig();
        }
        debug = getConfig().getBoolean("Debug", false);

        Bukkit.getPluginManager().registerEvents(this, this);
        Bukkit.getServer().getMessenger().registerOutgoingPluginChannel(this, CHANNEL);
        Bukkit.getMessenger().registerIncomingPluginChannel(this, CHANNEL, this);

        getLogger().info("JH_AuthMeBridge Spigot iniciado. Debug=" + debug + ".");
        debug("Canal de comunicacao registrado: " + CHANNEL + "; subcanal=" + SUBCHANNEL + ".");
        debug("AuthMe detectado=" + (Bukkit.getPluginManager().getPlugin("AuthMe") != null) + ".");
    }

    private void debug(String message) {
        if (debug) {
            getLogger().info("[DEBUG] " + message);
        }
    }
    
    @EventHandler
    public void onLogin(LoginEvent event) {
        if (event == null || event.getPlayer() == null) {
            debug("LoginEvent ignorado: evento ou jogador nulo.");
            return;
        }

        Player player = event.getPlayer();
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (DataOutputStream out = new DataOutputStream(bytes)) {
                out.writeUTF(SUBCHANNEL);
                out.writeUTF(ACTION_AUTH);
                out.writeUTF(player.getName());
            }

            player.sendPluginMessage(this, CHANNEL, bytes.toByteArray());
            debug("AUTH enviado ao proxy: jogador=" + player.getName()
                    + "; servidor=" + Bukkit.getServer().getName() + ".");
        } catch (IOException e) {
            getLogger().warning("Nao foi possivel notificar o proxy sobre o login de "
                    + player.getName() + ": " + e.getMessage());
        } catch (RuntimeException e) {
            getLogger().warning("Falha ao enviar AUTH do jogador " + player.getName()
                    + ": " + e.getMessage());
            if (debug) {
                e.printStackTrace();
            }
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        if (event != null && event.getPlayer() != null) {
            String key = event.getPlayer().getName().toLowerCase(Locale.ROOT);
            boolean removed = logados.remove(key);
            forceLoginPending.remove(key);
            debug("Quit: jogador=" + event.getPlayer().getName()
                    + "; estadoLocalRemovido=" + removed + ".");
        }
    }

    @Override
    public void onPluginMessageReceived(String channel, Player carrier, byte[] message) {
        if (channel == null || !CHANNEL.equals(channel)) {
            if (channel != null && CHANNEL.equalsIgnoreCase(channel)) {
                debug("Mensagem ignorada: canal com capitalizacao nao canonica '" + channel + "'.");
            }
            return;
        }

        if (carrier == null || !carrier.isOnline() || message == null) {
            debug("Mensagem BungeeCord ignorada: carrier nulo/offline ou payload nulo.");
            return;
        }

        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(message))) {
            String subChannel = in.readUTF();
            if (!SUBCHANNEL.equals(subChannel)) {
                return;
            }

            String action = in.readUTF();
            String requestedPlayer = in.readUTF();
            if (in.available() != 0) {
                debug("FORCE_LOGIN rejeitado: payload possui bytes extras; carrier="
                        + carrier.getName() + ".");
                return;
            }

            if (!ACTION_FORCE_LOGIN.equals(action)) {
                debug("Mensagem do bridge ignorada no Spigot: acao='" + action + "'.");
                return;
            }

            debug("FORCE_LOGIN recebido: carrier=" + carrier.getName()
                    + "; jogadorSolicitado=" + requestedPlayer + ".");

            if (!carrier.getName().equalsIgnoreCase(requestedPlayer)) {
                debug("FORCE_LOGIN rejeitado: nickname solicitado nao corresponde ao carrier.");
                return;
            }

            final Player player = carrier;
            final String key = player.getName().toLowerCase(Locale.ROOT);
            if (logados.contains(key) || forceLoginPending.contains(key)) {
                debug("FORCE_LOGIN ignorado: jogador ja autenticado ou com tarefa pendente: "
                        + player.getName() + ".");
                return;
            }

            forceLoginPending.add(key);
            debug("FORCE_LOGIN agendado para " + player.getName() + " (25 ticks).");

            new BukkitRunnable() {
                @Override
                public void run() {
                    forceLoginPending.remove(key);

                    if (!player.isOnline()) {
                        debug("FORCE_LOGIN cancelado: jogador desconectou antes da execucao: "
                                + player.getName() + ".");
                        return;
                    }

                    if (logados.contains(key)) {
                        debug("FORCE_LOGIN cancelado: jogador ja autenticado: " + player.getName() + ".");
                        return;
                    }

                    try {
                        Class.forName("fr.xephi.authme.api.API");
                        debug("Executando AuthMeLegacy.forceLogin para " + player.getName() + ".");
                        new AuthMeLegacy().forceLogin(player);
                        logados.add(key);
                        debug("FORCE_LOGIN concluido via AuthMeLegacy para " + player.getName() + ".");
                    } catch (ClassNotFoundException e) {
                        try {
                            debug("API legacy nao encontrada; tentando AuthMeAPIv3 para "
                                    + player.getName() + ".");
                            new AuthMeAPIv3().forceLogin(player);
                            logados.add(key);
                            debug("FORCE_LOGIN concluido via AuthMeAPIv3 para " + player.getName() + ".");
                        } catch (Exception e2) {
                            getLogger().severe("Falha no AuthMeAPIv3.forceLogin para "
                                    + player.getName() + ": " + e2.getMessage());
                            if (debug) {
                                e2.printStackTrace();
                            }
                            player.kickPlayer(e2.getLocalizedMessage() == null
                                    ? "AuthMeBridge error" : e2.getLocalizedMessage());
                        }
                    } catch (Exception e) {
                        getLogger().severe("Falha no AuthMeLegacy.forceLogin para "
                                + player.getName() + ": " + e.getMessage());
                        if (debug) {
                            e.printStackTrace();
                        }
                        player.kickPlayer("AuthMeBridge error");
                    }
                }
            }.runTaskLater(this, 25L);
        } catch (IOException e) {
            debug("Mensagem BungeeCord descartada: payload incompleto/invalido ("
                    + e.getMessage() + ").");
        } catch (RuntimeException e) {
            getLogger().warning("Erro ao processar mensagem do BungeeCord: " + e.getMessage());
            if (debug) {
                e.printStackTrace();
            }
        }
    }

    public boolean isLogged(Player player) {
        return player != null && isLogged(player.getName());
    }

    public boolean isLogged(String player) {
        return player != null && logados.contains(player.toLowerCase(Locale.ROOT));
    }
}
