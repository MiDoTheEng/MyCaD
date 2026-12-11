package com.mycad.app;

import com.mycad.core.cmd.CommandProcessor;
import com.mycad.core.model.Drawing;

import java.io.File;

/** One open drawing tab: the model, its editor state, its file and its view. */
final class Doc {
    final String key;              // stable id used for the autosave file name
    final CommandProcessor proc;
    String name;
    File file;                      // legacy private file (v0.1–0.3), null otherwise
    android.net.Uri uri;            // Documents/MyCaD/<name>.mycad once saved
    long savedRevision;
    long autosavedRevision;

    // view state (restored when switching tabs)
    double scale = Double.NaN, offX, offY;

    Doc(String key, Drawing d, String name) {
        this.key = key;
        this.proc = new CommandProcessor(d);
        this.proc.repeatDraw = true;     // keep drawing the same shape until Stop
        this.name = name;
        this.savedRevision = d.revision();
        this.autosavedRevision = d.revision();
    }

    Drawing drawing() { return proc.drawing; }

    boolean dirty() { return drawing().revision() != savedRevision; }
}
