package com.hotel.management.service;

import io.github.cdimascio.dotenv.Dotenv;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.*;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.*;

@Service
@SuppressWarnings("null")
public class SupabaseService {
    private static final Logger log = LoggerFactory.getLogger(SupabaseService.class);

    private final String supabaseUrl;
    private final String supabaseKey;
    private final RestTemplate restTemplate;

    public SupabaseService(Dotenv dotenv) {
        String configuredUrl = dotenv.get("SUPABASE_URL");
        this.supabaseUrl = configuredUrl == null ? null : configuredUrl.replaceAll("/+$", "");
        this.supabaseKey = dotenv.get("SUPABASE_PUBLISHABLE_KEY");
        this.restTemplate = new RestTemplate(new org.springframework.http.client.JdkClientHttpRequestFactory());
    }

    private void requireConfiguration() {
        if (supabaseUrl == null || supabaseUrl.isBlank() || supabaseKey == null || supabaseKey.isBlank()) {
            throw new IllegalStateException("Supabase is not configured. Set SUPABASE_URL and SUPABASE_PUBLISHABLE_KEY.");
        }
    }

    private HttpHeaders getHeaders() {
        HttpHeaders headers = new HttpHeaders();
        headers.set("apikey", supabaseKey);
        // New Supabase publishable/secret keys are opaque API keys, not JWTs.
        // Legacy anon keys are JWTs and still need Authorization to select the anon role.
        if (!supabaseKey.startsWith("sb_")) {
            headers.setBearerAuth(supabaseKey);
        }
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("Prefer", "return=representation");
        return headers;
    }

    private UriComponentsBuilder tableUrl(String table) {
        if (table == null || !table.matches("[A-Za-z_][A-Za-z0-9_]*")) {
            throw new IllegalArgumentException("Invalid Supabase table name.");
        }
        return UriComponentsBuilder.fromHttpUrl(supabaseUrl + "/rest/v1/" + table);
    }

    private UriComponentsBuilder addFilters(UriComponentsBuilder builder, Map<String, String> filters) {
        if (filters != null) {
            for (Map.Entry<String, String> entry : filters.entrySet()) {
                if (!entry.getKey().matches("[A-Za-z_][A-Za-z0-9_]*") || entry.getValue() == null) {
                    throw new IllegalArgumentException("Invalid Supabase filter.");
                }
                builder.queryParam(entry.getKey(), "eq." + entry.getValue());
            }
        }
        return builder;
    }

    public List<Map<String, Object>> select(String table, Map<String, String> equals, String orderBy, boolean desc) {
        return selectProjection(table, "*", equals, orderBy, desc);
    }

    public List<Map<String, Object>> selectProjection(String table, String projection,
                                                       Map<String, String> equals, String orderBy, boolean desc) {
        requireConfiguration();
        try {
            UriComponentsBuilder builder = tableUrl(table).queryParam("select", projection);
            addFilters(builder, equals);
            if (orderBy != null) {
                if (!orderBy.matches("[A-Za-z_][A-Za-z0-9_]*")) {
                    throw new IllegalArgumentException("Invalid Supabase order column.");
                }
                builder.queryParam("order", orderBy + "." + (desc ? "desc" : "asc"));
            }

            HttpEntity<String> entity = new HttpEntity<>(getHeaders());
            ResponseEntity<List<Map<String, Object>>> response = restTemplate.exchange(
                builder.build().encode().toUri(), HttpMethod.GET, entity,
                new ParameterizedTypeReference<>() {}
            );
            return response.getBody() == null ? List.of() : response.getBody();
        } catch (Exception e) {
            log.error("Supabase read failed for table {}", table, e);
            throw new IllegalStateException("Unable to read data from Supabase.", e);
        }
    }

    public void insert(String table, Map<String, Object> data) {
        requireConfiguration();
        try {
            restTemplate.postForEntity(tableUrl(table).build().toUri(), new HttpEntity<>(data, getHeaders()), String.class);
        } catch (Exception e) {
            log.error("Supabase insert failed for table {}", table, e);
            throw new IllegalStateException("Unable to save data to Supabase.", e);
        }
    }

    public void update(String table, String idCol, Object idVal, Map<String, Object> data) {
        if (!updateWhere(table, Map.of(idCol, String.valueOf(idVal)), data)) {
            throw new IllegalStateException("No matching record was updated.");
        }
    }

    /** Updates rows only when every supplied equality filter matches; the response reports whether any row changed. */
    public boolean updateWhere(String table, Map<String, String> filters, Map<String, Object> data) {
        requireConfiguration();
        UriComponentsBuilder builder = addFilters(tableUrl(table), filters);
        HttpEntity<Map<String, Object>> entity = new HttpEntity<>(data, getHeaders());
        try {
            ResponseEntity<String> response = restTemplate.exchange(
                builder.build().encode().toUri(), HttpMethod.PATCH, entity, String.class);
            String body = response.getBody();
            return body != null && !body.isBlank() && !"[]".equals(body.trim());
        } catch (Exception e) {
            log.error("Supabase update failed for table {}", table, e);
            throw new IllegalStateException("Unable to update data in Supabase.", e);
        }
    }

    public void delete(String table, String idCol, Object idVal) {
        requireConfiguration();
        UriComponentsBuilder builder = addFilters(tableUrl(table), Map.of(idCol, String.valueOf(idVal)));
        HttpEntity<String> entity = new HttpEntity<>(getHeaders());
        try {
            restTemplate.exchange(builder.build().encode().toUri(), HttpMethod.DELETE, entity, String.class);
        } catch (Exception e) {
            log.error("Supabase delete failed for table {}", table, e);
            throw new IllegalStateException("Unable to delete data from Supabase.", e);
        }
    }
}
