package io.github.sytbiu.flakehunter.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.server.transport.StdioServerTransportProvider;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Talks JSON-RPC to the real server over its stdio transport, as an MCP client would. */
class McpServerTest {

	@TempDir
	static Path work;

	static McpSyncServer server;

	static PipedOutputStream toServer;

	static BufferedReader fromServer;

	static final ObjectMapper JSON = new ObjectMapper();

	static final ExecutorService READER = Executors.newSingleThreadExecutor();

	static int nextId = 1;

	@BeforeAll
	static void start() throws IOException {
		PipedInputStream serverIn = new PipedInputStream(1 << 20);
		toServer = new PipedOutputStream(serverIn);
		PipedOutputStream serverOut = new PipedOutputStream();
		fromServer = new BufferedReader(new InputStreamReader(new PipedInputStream(serverOut, 1 << 20), StandardCharsets.UTF_8));
		server = FlakeHunterServer.start(new StdioServerTransportProvider(McpJsonDefaults.getMapper(), serverIn, serverOut));
		JsonNode init = request("initialize", Map.of("protocolVersion", "2025-06-18", "capabilities", Map.of(), "clientInfo",
				Map.of("name", "test", "version", "1")));
		assertEquals(FlakeHunterServer.NAME, init.at("/result/serverInfo/name").asString());
		send(Map.of("jsonrpc", "2.0", "method", "notifications/initialized"));
	}

	@AfterAll
	static void stop() {
		server.closeGracefully();
		READER.shutdownNow();
	}

	private static void send(Map<String, Object> message) throws IOException {
		toServer.write((JSON.writeValueAsString(message) + "\n").getBytes(StandardCharsets.UTF_8));
		toServer.flush();
	}

	private static JsonNode request(String method, Object params) throws IOException {
		int id = nextId++;
		send(Map.of("jsonrpc", "2.0", "id", id, "method", method, "params", params));
		while (true) {
			Future<String> line = READER.submit(fromServer::readLine);
			String text;
			try {
				text = line.get(60, TimeUnit.SECONDS);
			}
			catch (Exception e) {
				throw new AssertionError("No answer to " + method, e);
			}
			assertNotNull(text, "server closed its output");
			JsonNode node = JSON.readTree(text);
			if (node.has("id") && node.get("id").asInt() == id) {
				return node;
			}
		}
	}

	private static JsonNode call(String tool, Map<String, Object> arguments) throws IOException {
		return request("tools/call", Map.of("name", tool, "arguments", arguments)).get("result");
	}

	@Test
	void listsFourToolsThatSayTheyRunCode() throws IOException {
		JsonNode tools = request("tools/list", Map.of()).at("/result/tools");
		List<String> names = new ArrayList<>();
		for (JsonNode tool : tools) {
			names.add(tool.get("name").asString());
			assertFalse(tool.at("/annotations/readOnlyHint").asBoolean(true), tool.toString());
			assertTrue(tool.at("/annotations/destructiveHint").asBoolean(false), tool.toString());
			assertTrue(tool.at("/inputSchema/required").toString().contains("project_dir"), tool.toString());
		}
		assertEquals(List.of("diagnose_flaky_test", "scan_test_order", "run_tests_in_order", "list_tests"), names);
	}

	@Test
	void missingArgumentsAreReportedAsToolErrors() throws IOException {
		JsonNode result = call("diagnose_flaky_test", Map.of("project_dir", work.toString()));
		assertTrue(result.get("isError").asBoolean(), result.toString());
		assertTrue(result.at("/content/0/text").asString().contains("test"), result.toString());
	}

	@Test
	void relativeProjectDirIsRefused() throws IOException {
		JsonNode result = call("list_tests", Map.of("project_dir", "some/relative/dir"));
		assertTrue(result.get("isError").asBoolean());
		assertTrue(result.at("/content/0/text").asString().contains("absolute"), result.toString());
	}

	@Test
	void directoryWithoutABuildIsExplained() throws IOException {
		JsonNode result = call("list_tests", Map.of("project_dir", work.toString()));
		assertTrue(result.get("isError").asBoolean());
		assertTrue(result.at("/content/0/text").asString().contains("pom.xml"), result.toString());
	}

}
