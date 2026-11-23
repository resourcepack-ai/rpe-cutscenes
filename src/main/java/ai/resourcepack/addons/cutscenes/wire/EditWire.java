// GENERATED from Studio's description of this wire. Do not edit by hand.
package ai.resourcepack.addons.cutscenes.wire;

import java.util.List;

/**
 * The messages of a {@code /cutscene edit} session, as Gson reads and writes them.
 *
 * <p>The other end is Studio's edit-session wire, the one RP Engine's
 * {@code /rp edit} uses: a session of kind {@code cutscene}, carrying one
 * scene as JSON, and the area, the catalogue and the server's packs as
 * assets uploaded beside it.
 *
 * <p><strong>Generated.</strong> Studio writes this file from the same
 * description it writes its own side from, so the two cannot disagree about a
 * field's name or type. Do not edit it by hand.
 */
public final class EditWire {

    private EditWire() {
    }

    public static final class Open {
        public String client;
        public String kind;
        public String label;
        public String minecraftVersion;
        public Cutscene cutscene;
    }

    /** A scene being edited, and the assets uploaded beside it. */
    public static final class Cutscene {
        public String id;
        public com.google.gson.JsonObject scene;
        public String snapshot;
        public String catalogue;
        public List<CutscenePack> packs;
        public String opener;
    }

    public static final class CutscenePack {
        public String sha1;
        public double size;
        public String bundle;
    }

    public static final class Opened {
        public String id;
        public String url;
        public String pullToken;
        public String expiresAt;
        public int revision;
    }

    public static final class Status {
        public String id;
        public String kind;
        public String label;
        public int revision;
        public String expiresAt;
        public Boolean opened;
        public Integer playRevision;
    }

    public static final class Pull {
        public String id;
        public String kind;
        public int revision;
        public List<File> files;
        public com.google.gson.JsonObject cutscene;
    }

    public static final class File {
        public String path;
        public String encoding;
        public String content;
    }

    /** An error body, which every route answers with when it refuses. */
    public static final class Failure {
        public String error;
    }
}
