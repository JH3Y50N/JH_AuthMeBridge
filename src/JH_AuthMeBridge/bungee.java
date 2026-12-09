package JH_AuthMeBridge;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.google.common.io.ByteStreams;

import net.md_5.bungee.api.ChatColor;
import net.md_5.bungee.api.CommandSender;
import net.md_5.bungee.api.chat.TextComponent;
import net.md_5.bungee.api.connection.ProxiedPlayer;
import net.md_5.bungee.api.connection.Server;
import net.md_5.bungee.api.event.ChatEvent;
import net.md_5.bungee.api.event.PlayerDisconnectEvent;
import net.md_5.bungee.api.event.PluginMessageEvent;
import net.md_5.bungee.api.event.ServerSwitchEvent;
import net.md_5.bungee.api.plugin.Command;
import net.md_5.bungee.api.plugin.Listener;
import net.md_5.bungee.api.plugin.Plugin;
import net.md_5.bungee.config.Configuration;
import net.md_5.bungee.config.YamlConfiguration;
import net.md_5.bungee.event.EventHandler;
import net.md_5.bungee.event.EventPriority;

public class bungee extends Plugin implements Listener {

    private static final String CHANNEL = "BungeeCord";
    private static final String SUBCHANNEL = "JH_AuthMeBridge";
    private static final String ACTION_AUTH = "AUTH";
    private static final String ACTION_FORCE_LOGIN = "FORCE_LOGIN";

    private Configuration config;
    private boolean debug;

    private final List<String> lobbyes = new ArrayList<String>();
    private final List<String> comandos = new ArrayList<String>();
    private final Map<String, Boolean> logados = new HashMap<String, Boolean>();

    @Override
    public void onEnable() {
        getProxy().getPluginManager().registerListener(this, this);

        try {
            loadConfig();
        } catch (IOException e) {
            getLogger().severe("Nao foi possivel carregar config.yml: " + e.getMessage());
            e.printStackTrace();
        }

        getProxy().getPluginManager().registerCommand(this, new Command("jh_authmebridge") {
            @Override
            public void execute(CommandSender sender, String[] args) {
                if (!sender.hasPermission("jh_authmebridge.reload")) {
                    sender.sendMessage(new TextComponent("§cYou do not have permission to run this command!"));
                    return;
                }

                try {
                    loadConfig();
                    sender.sendMessage(new TextComponent("§aJH_AuthMeBridge: configuracao recarregada."));
                    debug("Configuracao recarregada por " + sender.getName() + ".");
                } catch (IOException e) {
                    sender.sendMessage(new TextComponent("§cErro ao carregar config.yml. Verifique o console."));
                    e.printStackTrace();
                }
            }
        });

        getLogger().info("JH_AuthMeBridge iniciado. Debug=" + debug + ".");
        debug("Canal de comunicacao: " + CHANNEL + "; subcanal: " + SUBCHANNEL + ".");
        debug("Servidores de login configurados: " + lobbyes + ".");
    }

    private void loadConfig() throws IOException {
        if (!getDataFolder().exists() && !getDataFolder().mkdirs()) {
            throw new IOException("Nao foi possivel criar a pasta do plugin.");
        }

        File file = new File(getDataFolder(), "config.yml");
        if (!file.exists()) {
            if (!file.createNewFile()) {
                throw new IOException("Nao foi possivel criar config.yml.");
            }

            try (InputStream in = getResourceAsStream("config.yml");
                 OutputStream out = new FileOutputStream(file)) {
                if (in == null) {
                    throw new IOException("config.yml nao foi encontrado dentro do JAR.");
                }
                ByteStreams.copy(in, out);
            }
        }

        config = YamlConfiguration.getProvider(YamlConfiguration.class).load(file);
        if (!config.contains("Debug")) {
            config.set("Debug", false);
            YamlConfiguration.getProvider(YamlConfiguration.class).save(config, file);
        }
        debug = config.getBoolean("Debug", true);

        comandos.clear();
        lobbyes.clear();

        for (String command : config.getStringList("CommandsAllowed")) {
            if (command != null && !command.trim().isEmpty()) {
                comandos.add(command.toLowerCase(Locale.ROOT));
            }
        }

        for (String server : config.getStringList("Lobbyes")) {
            if (server != null && !server.trim().isEmpty()) {
                lobbyes.add(server.toLowerCase(Locale.ROOT));
            }
        }

        debug("Configuracao carregada. CommandsAllowed=" + comandos
                + "; Lobbyes=" + lobbyes + "; NeedLoginServerChange="
                + config.getBoolean("NeedLoginServerChange", true) + ".");
    }

    private Configuration getConfig() {
        return config;
    }

    private void debug(String message) {
        if (debug) {
            getLogger().info("[DEBUG] " + message);
        }
    }

    public void saveConfig(String ignored) {
        File file = new File(getDataFolder(), "config.yml");
        try {
            YamlConfiguration.getProvider(YamlConfiguration.class).save(getConfig(), file);
        } catch (IOException e) {
            getLogger().severe("Nao foi possivel salvar config.yml: " + e.getMessage());
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPluginMessage(PluginMessageEvent event) {
        if (event == null || event.getTag() == null) {
            return;
        }

        if (!CHANNEL.equals(event.getTag())) {
            if (CHANNEL.equalsIgnoreCase(event.getTag())) {
                debug("Mensagem ignorada: identificador de canal nao canonico '"
                        + event.getTag() + "'.");
            }
            return;
        }

        Object sender = event.getSender();
        Object receiver = event.getReceiver();

        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(event.getData()))) {
            String subChannel = in.readUTF();
            if (!SUBCHANNEL.equals(subChannel)) {
                return;
            }

            event.setCancelled(true);

            String action = in.readUTF();
            String requestedPlayer = in.readUTF();
            if (in.available() != 0) {
                debug("AUTH rejeitado: payload possui bytes extras.");
                return;
            }

            if (!ACTION_AUTH.equals(action)) {
                debug("Mensagem do bridge ignorada: acao inesperada '" + action + "'.");
                return;
            }

            if (!(sender instanceof Server)) {
                debug("AUTH rejeitado: remetente nao e backend Server ("
                        + className(sender) + "). Possivel mensagem originada pelo cliente.");
                return;
            }

            if (!(receiver instanceof ProxiedPlayer)) {
                debug("AUTH rejeitado: destinatario nao e ProxiedPlayer ("
                        + className(receiver) + ").");
                return;
            }

            Server source = (Server) sender;
            ProxiedPlayer player = (ProxiedPlayer) receiver;

            if (player.getServer() == null) {
                debug("AUTH rejeitado para " + player.getName() + ": jogador sem servidor atual.");
                return;
            }

            String sourceServer = source.getInfo().getName();
            String currentServer = player.getServer().getInfo().getName();
            if (!sourceServer.equalsIgnoreCase(currentServer)) {
                debug("AUTH rejeitado para " + player.getName() + ": mensagem veio de '"
                        + sourceServer + "', mas jogador esta em '" + currentServer + "'.");
                return;
            }

            if (!player.getName().equalsIgnoreCase(requestedPlayer)) {
                debug("AUTH rejeitado: backend '" + sourceServer + "' tentou autenticar '"
                        + requestedPlayer + "' pela conexao de '" + player.getName() + "'.");
                return;
            }

            String key = player.getName().toLowerCase(Locale.ROOT);
            boolean wasLogged = logados.containsKey(key);
            logados.put(key, true);

            debug("AUTH ACEITO: jogador=" + player.getName() + "; backend=" + sourceServer
                    + "; jaEstavaAutenticado=" + wasLogged + ".");
        } catch (IOException e) {
            debug("Mensagem do bridge descartada: payload incompleto ou invalido ("
                    + e.getMessage() + ").");
        }
    }

    private String className(Object object) {
        return object == null ? "null" : object.getClass().getName();
    }

    @EventHandler
    public void onPlayerLeave(PlayerDisconnectEvent event) {
        if (event != null && event.getPlayer() != null) {
            String key = event.getPlayer().getName().toLowerCase(Locale.ROOT);
            boolean removed = logados.remove(key) != null;
            debug("Disconnect: jogador=" + event.getPlayer().getName()
                    + "; estadoAutenticadoRemovido=" + removed + ".");
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onChat(ChatEvent event) {
        if (event == null || event.isCancelled() || !(event.getSender() instanceof ProxiedPlayer)) {
            return;
        }

        ProxiedPlayer player = (ProxiedPlayer) event.getSender();
        if (isLogged(player)) {
            return;
        }

        if (event.isCommand()) {
            String[] parts = event.getMessage().split(" ", 2);
            String command = parts[0].toLowerCase(Locale.ROOT);
            if (comandos.contains(command)) {
                debug("Comando pre-login permitido: jogador=" + player.getName()
                        + "; comando=" + command + ".");
                return;
            }

            debug("Comando pre-login bloqueado: jogador=" + player.getName()
                    + "; comando=" + command + "; autenticado=false.");
        } else {
            debug("Chat bloqueado: jogador=" + player.getName() + "; autenticado=false.");
        }

        event.setCancelled(true);
        String message = getConfig().getString("NeedLoginToEnter", "&cYou must be logged in to this");
        TextComponent component = new TextComponent(ChatColor.translateAlternateColorCodes('&', message));
        player.sendMessage(component);
    }

    @EventHandler
    public void onServerSwitch(ServerSwitchEvent event) {
        if (event == null || event.getPlayer() == null) {
            return;
        }

        ProxiedPlayer player = event.getPlayer();
        String serverName = player.getServer() == null
                ? "<sem-servidor>" : player.getServer().getInfo().getName();

        if (isLogged(player)) {
            debug("ServerSwitch: jogador=" + player.getName() + "; servidor=" + serverName
                    + "; autenticado=true; enviando FORCE_LOGIN.");
            sendForceLogin(player);
            return;
        }

        debug("ServerSwitch: jogador=" + player.getName() + "; servidor=" + serverName
                + "; autenticado=false.");

        if (player.getServer() != null
                && !lobbyes.contains(serverName.toLowerCase(Locale.ROOT))) {
            String message = getConfig().getString("KickMessageNeedLogged",
                    "&cYou must be logged in to enter this server");
            TextComponent kickReason = new TextComponent(ChatColor.translateAlternateColorCodes('&', message));
            kickReason.setColor(ChatColor.RED);
            debug("Expulsando " + player.getName() + ": tentou entrar em servidor protegido sem login.");
            player.disconnect(kickReason);
        }
    }

    private void sendForceLogin(ProxiedPlayer player) {
        if (player == null || !player.isConnected() || player.getServer() == null) {
            debug("FORCE_LOGIN nao enviado: jogador desconectado ou sem servidor.");
            return;
        }

        String serverName = player.getServer().getInfo().getName();
        try {
            ByteArrayOutputStream stream = new ByteArrayOutputStream();
            try (DataOutputStream out = new DataOutputStream(stream)) {
                out.writeUTF(SUBCHANNEL);
                out.writeUTF(ACTION_FORCE_LOGIN);
                out.writeUTF(player.getName());
            }

            player.getServer().sendData(CHANNEL, stream.toByteArray());
            debug("FORCE_LOGIN enviado: jogador=" + player.getName() + "; servidor=" + serverName + ".");
        } catch (IOException e) {
            getLogger().warning("Nao foi possivel enviar FORCE_LOGIN para "
                    + player.getName() + ": " + e.getMessage());
        }
    }

    public boolean isLogged(ProxiedPlayer player) {
        return player != null && isLogged(player.getName());
    }

    public boolean isLogged(String player) {
        return player != null && logados.containsKey(player.toLowerCase(Locale.ROOT));
    }
}
