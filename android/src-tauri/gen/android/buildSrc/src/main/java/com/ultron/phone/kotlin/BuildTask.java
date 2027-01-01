import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.logging.LogLevel;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.TaskAction;
import org.gradle.process.ExecOperations;
import org.gradle.process.ExecResult;

import javax.inject.Inject;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Runs the Tauri CLI for one Android target. The same task as BuildTask.kt, in Java. */
public abstract class BuildTask extends DefaultTask {
    @Inject
    protected abstract ExecOperations getExecOperations();

    private String rootDirRel;
    private String projectDir;
    private String target;
    private Boolean release;

    @Input
    public String getRootDirRel() {
        return rootDirRel;
    }

    public void setRootDirRel(String rootDirRel) {
        this.rootDirRel = rootDirRel;
    }

    @Input
    public String getProjectDir() {
        return projectDir;
    }

    public void setProjectDir(String projectDir) {
        this.projectDir = projectDir;
    }

    @Input
    public String getTarget() {
        return target;
    }

    public void setTarget(String target) {
        this.target = target;
    }

    @Input
    public Boolean getRelease() {
        return release;
    }

    public void setRelease(Boolean release) {
        this.release = release;
    }

    @TaskAction
    public void assemble() throws Exception {
        try {
            runTauriCli("node");
        } catch (Exception e) {
            if (isWindows()) {
                Exception last = e;
                for (String fallback : new String[]{"node.exe", "node.cmd", "node.bat"}) {
                    try {
                        runTauriCli(fallback);
                        return;
                    } catch (Exception fe) {
                        last = fe;
                    }
                }
                throw last;
            }
            throw e;
        }
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase().contains("windows");
    }

    private void runTauriCli(String executable) {
        if (rootDirRel == null) throw new GradleException("rootDirRel cannot be null");
        if (target == null) throw new GradleException("target cannot be null");
        if (release == null) throw new GradleException("release cannot be null");

        List<String> args = new ArrayList<>(Arrays.asList(
                "../../frontend/node_modules/@tauri-apps/cli/tauri.js", "android", "android-studio-script"));
        if (getLogger().isEnabled(LogLevel.DEBUG)) {
            args.add("-vv");
        } else if (getLogger().isEnabled(LogLevel.INFO)) {
            args.add("-v");
        }
        if (release) {
            args.add("--release");
        }
        args.add("--target");
        args.add(target);

        ExecResult result = getExecOperations().exec(spec -> {
            spec.setWorkingDir(new File(projectDir, rootDirRel));
            spec.setExecutable(executable);
            spec.setArgs(args);
        });
        result.assertNormalExitValue();
    }
}
