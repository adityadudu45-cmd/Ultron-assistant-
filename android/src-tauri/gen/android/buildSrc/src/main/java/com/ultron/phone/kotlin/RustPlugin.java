import com.android.build.api.dsl.ApplicationExtension;
import org.gradle.api.DefaultTask;
import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.tasks.TaskProvider;

import java.util.Arrays;
import java.util.List;

/**
 * The same plugin as the Kotlin original (RustPlugin.kt), written in Java: buildSrc then needs no
 * Kotlin compiler, so it never asks the Gradle Plugin Portal for the kotlin-dsl plugin.
 */
public class RustPlugin implements Plugin<Project> {
    public static final String TASK_GROUP = "rust";
    private Config config;

    private static String capitalize(String s) {
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private static List<String> listProp(Project project, String name, List<String> fallback) {
        Object v = project.findProperty(name);
        return v instanceof String ? Arrays.asList(((String) v).split(",")) : fallback;
    }

    @Override
    public void apply(Project project) {
        config = project.getExtensions().create("rust", Config.class);

        List<String> defaultAbiList = Arrays.asList("arm64-v8a", "armeabi-v7a", "x86", "x86_64");
        List<String> abiList = listProp(project, "abiList", defaultAbiList);
        List<String> defaultArchList = Arrays.asList("arm64", "arm", "x86", "x86_64");
        List<String> archList = listProp(project, "archList", defaultArchList);
        List<String> targetsList = listProp(project, "targetList", Arrays.asList("aarch64", "armv7", "i686", "x86_64"));

        project.getExtensions().configure(ApplicationExtension.class, ext -> {
            ext.getFlavorDimensions().add("abi");
            ext.getProductFlavors().create("universal", flavor -> {
                flavor.setDimension("abi");
                flavor.getNdk().getAbiFilters().addAll(abiList);
            });
            for (int i = 0; i < defaultArchList.size(); i++) {
                final int index = i;
                ext.getProductFlavors().create(defaultArchList.get(i), flavor -> {
                    flavor.setDimension("abi");
                    flavor.getNdk().getAbiFilters().add(defaultAbiList.get(index));
                });
            }
        });

        project.afterEvaluate(p -> {
            for (String profile : new String[]{"debug", "release"}) {
                String profileCapitalized = capitalize(profile);
                DefaultTask buildTask = project.getTasks().maybeCreate("rustBuildUniversal" + profileCapitalized, DefaultTask.class);
                buildTask.setGroup(TASK_GROUP);
                buildTask.setDescription("Build dynamic library in " + profile + " mode for all targets");

                project.getTasks().getByName("mergeUniversal" + profileCapitalized + "JniLibFolders").dependsOn(buildTask);

                for (int i = 0; i < targetsList.size(); i++) {
                    String targetName = targetsList.get(i);
                    String targetArch = archList.get(i);
                    String targetArchCapitalized = capitalize(targetArch);
                    TaskProvider<BuildTask> targetBuildTask = project.getTasks().register(
                            "rustBuild" + targetArchCapitalized + profileCapitalized,
                            BuildTask.class,
                            task -> {
                                task.setGroup(TASK_GROUP);
                                task.setDescription("Build dynamic library in " + profile + " mode for " + targetArch);
                                task.setRootDirRel(config.getRootDirRel());
                                task.setProjectDir(project.getProjectDir().getPath());
                                task.setTarget(targetName);
                                task.setRelease(profile.equals("release"));
                            }
                    );
                    buildTask.dependsOn(targetBuildTask);
                    project.getTasks().getByName("merge" + targetArchCapitalized + profileCapitalized + "JniLibFolders").dependsOn(targetBuildTask);
                }
            }
        });
    }
}
