package com.shadow.dixeolauncher.service.diagnostic;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

// Consulta el estado en tiempo real del servidor de Minecraft mediante Server List Ping (TCP 25565)
public final class ServerStatusService {

	public record ServerStatus(
		boolean online,
		int onlinePlayers,
		int maxPlayers,
		long pingMs,
		String label
	) {
	}

	private static final int DEFAULT_PORT = 25565;
	private static final int PROTOCOL_1_21_4 = 769;
	private static final int TIMEOUT_MS = 3500;

	private static final ExecutorService PING_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "DixeoLauncher-ServerPing");
		t.setDaemon(true);
		return t;
	});

	public CompletableFuture<ServerStatus> pingAsync(String rawAddress) {
		return CompletableFuture.supplyAsync(() -> pingInternal(rawAddress), PING_EXECUTOR);
	}

	private ServerStatus pingInternal(String rawAddress) {
		String addr = (rawAddress == null || rawAddress.isBlank()) ? "kanosquidgames.ddns.net" : rawAddress.trim();
		String host = addr;
		int port = DEFAULT_PORT;
		int colonIdx = addr.lastIndexOf(':');
		if (colonIdx > 0 && colonIdx < addr.length() - 1) {
			try {
				port = Integer.parseInt(addr.substring(colonIdx + 1));
				host = addr.substring(0, colonIdx);
			} catch (NumberFormatException ignored) {
			}
		}

		long startNanos = System.nanoTime();
		try (Socket socket = new Socket()) {
			socket.connect(new InetSocketAddress(host, port), TIMEOUT_MS);
			socket.setSoTimeout(TIMEOUT_MS);

			DataOutputStream out = new DataOutputStream(socket.getOutputStream());
			DataInputStream in = new DataInputStream(socket.getInputStream());

			// Handshake packet (ID 0x00) con nextState = 1 (Status)
			ByteArrayOutputStream handshakeBytes = new ByteArrayOutputStream();
			DataOutputStream handshake = new DataOutputStream(handshakeBytes);
			writeVarInt(handshake, 0x00);
			writeVarInt(handshake, PROTOCOL_1_21_4);
			byte[] hostBytes = host.getBytes(StandardCharsets.UTF_8);
			writeVarInt(handshake, hostBytes.length);
			handshake.write(hostBytes);
			handshake.writeShort(port);
			writeVarInt(handshake, 1);
			sendPacket(out, handshakeBytes.toByteArray());

			// Status Request packet (ID 0x00 vacio)
			sendPacket(out, new byte[]{0x00});

			// Respuesta Status Response
			readVarInt(in); // packet length
			int packetId = readVarInt(in);
			if (packetId != 0x00) {
				long pingMs = Math.max(1L, (System.nanoTime() - startNanos) / 1_000_000L);
				return new ServerStatus(true, -1, -1, pingMs, "ONLINE · " + pingMs + "ms");
			}

			int jsonLen = readVarInt(in);
			byte[] jsonBytes = in.readNBytes(Math.min(jsonLen, 65536));
			long pingMs = Math.max(1L, (System.nanoTime() - startNanos) / 1_000_000L);

			String jsonStr = new String(jsonBytes, StandardCharsets.UTF_8);
			JsonObject root = JsonParser.parseString(jsonStr).getAsJsonObject();
			int online = -1;
			int max = -1;
			if (root.has("players") && root.get("players").isJsonObject()) {
				JsonObject players = root.getAsJsonObject("players");
				if (players.has("online")) online = players.get("online").getAsInt();
				if (players.has("max")) max = players.get("max").getAsInt();
			}

			String label = (online >= 0 && max >= 0)
				? String.format("ONLINE · %d/%d · %dms", online, max, pingMs)
				: String.format("ONLINE · %dms", pingMs);
			return new ServerStatus(true, online, max, pingMs, label);
		} catch (Exception ex) {
			return new ServerStatus(false, 0, 0, -1L, "OFFLINE / EN ESPERA");
		}
	}

	private static void sendPacket(DataOutputStream out, byte[] payload) throws IOException {
		writeVarInt(out, payload.length);
		out.write(payload);
		out.flush();
	}

	private static void writeVarInt(DataOutputStream out, int value) throws IOException {
		int v = value;
		while (true) {
			if ((v & 0xFFFFFF80) == 0) {
				out.writeByte(v);
				return;
			}
			out.writeByte((v & 0x7F) | 0x80);
			v >>>= 7;
		}
	}

	private static int readVarInt(DataInputStream in) throws IOException {
		int numRead = 0;
		int result = 0;
		byte read;
		do {
			read = in.readByte();
			int value = (read & 0b01111111);
			result |= (value << (7 * numRead));
			numRead++;
			if (numRead > 5) {
				throw new IOException("VarInt demasiado grande");
			}
		} while ((read & 0b10000000) != 0);
		return result;
	}
}
