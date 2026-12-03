package com.b2b.orders.infrastructure.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.stream.Collectors;
import org.yaml.snakeyaml.Yaml;

/** Validates real response bodies against the component schemas of contracts/openapi/order-processor.yaml. */
final class OpenApiContract {

    private static final Path CONTRACT = Path.of("..", "contracts", "openapi", "order-processor.yaml");
    private static final ObjectMapper JSON = new ObjectMapper();

    private final JsonNode components;

    OpenApiContract() throws IOException {
        try (Reader reader = Files.newBufferedReader(CONTRACT)) {
            this.components = JSON.valueToTree(new Yaml().<java.util.Map<String, Object>>load(reader)).get("components");
        }
    }

    Set<String> violations(String schemaName, String body) throws IOException {
        ObjectNode root = JSON.createObjectNode();
        root.put("$ref", "#/components/schemas/" + schemaName);
        root.set("components", components);
        JsonSchema schema = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012).getSchema(root);
        return schema.validate(JSON.readTree(body)).stream().map(Object::toString).collect(Collectors.toSet());
    }
}
