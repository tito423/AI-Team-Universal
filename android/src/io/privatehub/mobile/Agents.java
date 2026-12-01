package io.privatehub.mobile;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Agents found on the user's computer, as its dashboard last reported them. */
final class Agents {
    static final class Agent {
        final String id;
        final String name;
        Agent(String id, String name) { this.id = id; this.name = name; }
    }

    private Agents() { }

    static void refresh(Context context) {
        try {
            HubRequest.Response response = HubRequest.get(Endpoint.TEAM, "api/agents", true);
            if (response.code != 200) return;
            context.getSharedPreferences("agents", Context.MODE_PRIVATE).edit()
                    .putString("list", response.data.getJSONArray("agents").toString()).apply();
        } catch (java.io.IOException | JSONException offline) {
            // The last known list stays.
        }
    }

    static List<Agent> ready(Context context) { return list(context, true); }

    static List<Agent> all(Context context) { return list(context, false); }

    static String name(Context context, String id) {
        for (Agent agent : all(context)) if (agent.id.equals(id)) return agent.name;
        return id;
    }

    static String[] names(List<Agent> agents, String first) {
        List<String> out = new ArrayList<>();
        if (first != null) out.add(first);
        for (Agent agent : agents) out.add(agent.name);
        return out.toArray(new String[0]);
    }

    private static List<Agent> list(Context context, boolean onlyReady) {
        List<Agent> out = new ArrayList<>();
        try {
            JSONArray saved = new JSONArray(context.getSharedPreferences("agents", Context.MODE_PRIVATE).getString("list", "[]"));
            for (int i = 0; i < saved.length(); i++) {
                JSONObject item = saved.getJSONObject(i);
                if (!onlyReady || item.optBoolean("ready")) out.add(new Agent(item.getString("id"), item.getString("name")));
            }
        } catch (JSONException damaged) {
            return new ArrayList<>();
        }
        return out;
    }
}
