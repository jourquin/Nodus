# JPositionChooser

`JPositionChooser` is a Swing component for picking a position in a rectangular area. It
offers six positions across the top and bottom rows or nine positions in a full grid.
The default layout shows thumbnails. Turn on compact mode to show directional arrows.
The component draws its own icons and has no external dependencies.

## Build

The project targets Java 11. Install JDK 11 or later and Apache Ant 1.10.2 or later.

```sh
ant clean jar
```

In Eclipse, choose **File → Import → General → Existing Projects into Workspace**,
select this directory, and import the project as **JPositionChooser**. In the Eclipse
preferences, associate an installed JDK 11 with the **JavaSE-11** execution environment.
Right-click `build.xml` and choose **Run As → Ant Build** to package the Java 11 JAR.
The Eclipse Java builder and the Ant build use separate output folders.

Both build commands produce `build/JPositionChooser.jar`.

## Use in a Swing application

Construct and update the chooser on Swing's Event Dispatch Thread. The `position`
property fires when a user or the application changes the selection.

```java
import javax.swing.JFrame;
import javax.swing.JPositionChooser;
import javax.swing.SwingUtilities;

public class Example {
    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            JFrame frame = new JFrame("Choose a position");
            JPositionChooser chooser = new JPositionChooser(
                    JPositionChooser.SIX_POSITIONS, JPositionChooser.Position.TOP_LEFT);
            // chooser.setCompact(true); // Use the compact arrows.
            chooser.addPropertyChangeListener(JPositionChooser.POSITION_PROPERTY,
                    event -> System.out.println(event.getNewValue()));
            frame.add(chooser);
            frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
            frame.pack();
            frame.setLocationRelativeTo(null);
            frame.setVisible(true);
        });
    }
}
```

`new JPositionChooser()` uses the full nine-position grid. Call `setCompact(false)`
to restore the thumbnails after using compact mode.

The class belongs to the `javax.swing` package, which is owned by Java's
`java.desktop` module. Compile and run consumers with the JAR as a module patch.
Save the example as `Example.java` alongside the JAR and run these commands with
JDK 11 or later.

```sh
javac --release 11 --patch-module java.desktop=JPositionChooser.jar Example.java
java --patch-module java.desktop=JPositionChooser.jar -cp . Example
```

## Publish a release

Use the contents of this directory as the root of the GitHub repository. Build with
`ant clean jar` and upload `build/JPositionChooser.jar` as an asset on the
corresponding tagged GitHub release. The repository provides the corresponding
source and build instructions. The JAR includes the license in `META-INF/LICENSE`.

## License

Originally developed for Nodus. Distributed under the GNU General Public License,
version 3 or later. [License text](LICENSE)
