/*
 * Copyright (c) 1991-2027 Université catholique de Louvain
 * This file is part of Nodus, distributed under the GNU GPL, version 3 or later.
 */

package edu.uclouvain.core.nodus.mappanel.printing;

import com.bbn.openmap.Environment;
import com.bbn.openmap.Layer;
import com.bbn.openmap.proj.Projection;
import com.bbn.openmap.util.I18n;
import edu.uclouvain.core.nodus.NodusC;
import edu.uclouvain.core.nodus.NodusMapPanel;
import edu.uclouvain.core.nodus.NodusProject;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dialog;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.event.KeyEvent;
import java.awt.print.Book;
import java.awt.print.PageFormat;
import java.awt.print.Paper;
import java.awt.print.PrinterAbortException;
import java.awt.print.PrinterJob;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import javax.print.attribute.HashPrintRequestAttributeSet;
import javax.print.attribute.PrintRequestAttributeSet;
import javax.print.attribute.standard.MediaPrintableArea;
import javax.print.attribute.standard.MediaSizeName;
import javax.print.attribute.standard.OrientationRequested;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JSpinner;
import javax.swing.KeyStroke;
import javax.swing.SpinnerNumberModel;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.filechooser.FileNameExtensionFilter;

/** Page setup and live preview for printing or saving the current map as a PDF. */
public final class MapPrintDlg extends JDialog {
  private static final long serialVersionUID = 1L;
  private static final I18n i18n = Environment.getI18n();

  private record PaperSize(String label, MediaSizeName media) {
    @Override
    public String toString() {
      return label;
    }
  }

  @FunctionalInterface
  private interface OutputOperation {
    void run() throws Exception;
  }

  /** Project name used for the job and default file name. */
  private final String projectName;

  /** Initial folder for the PDF chooser. */
  private final String projectFolder;

  /** The current page preview. */
  private final MapPrintPreview preview = new MapPrintPreview();

  /** Paper and layout controls. */
  private final JComboBox<PaperSize> paper = new JComboBox<>(new PaperSize[] {
      new PaperSize("A2", MediaSizeName.ISO_A2),
      new PaperSize("A3", MediaSizeName.ISO_A3),
      new PaperSize("A4", MediaSizeName.ISO_A4),
      new PaperSize("A5", MediaSizeName.ISO_A5),
      new PaperSize(text("Letter", "Letter"), MediaSizeName.NA_LETTER),
      new PaperSize(text("Legal", "Legal"), MediaSizeName.NA_LEGAL)
  });

  /** Page orientation. */
  private final JComboBox<String> orientation =
      new JComboBox<>(new String[] {text("Portrait", "Portrait"), text("Landscape", "Landscape")});

  /** Margins in millimeters, measured relative to the selected orientation. */
  private final JSpinner leftMargin = marginSpinner();

  /** Top margin in millimeters. */
  private final JSpinner topMargin = marginSpinner();

  /** Right margin in millimeters. */
  private final JSpinner rightMargin = marginSpinner();

  /** Bottom margin in millimeters. */
  private final JSpinner bottomMargin = marginSpinner();

  /** Percentage of the largest map that fits inside the margins. */
  private final JSpinner size = new JSpinner(new SpinnerNumberModel(100, 1, 100, 5));

  /** Whether the map is centered in the printable area. */
  private final JCheckBox center = new JCheckBox(text("Center_map", "Center map"), true);

  /** Status feedback and output controls. */
  private final JLabel status = new JLabel(" ");

  /** Closes the dialog. */
  private final JButton close = new JButton(text("Close", "Close"));

  /** Saves the previewed page as a PDF. */
  private final JButton save = new JButton(text("Save_PDF", "Save PDF…"));

  /** Opens the print service dialog. */
  private final JButton print = new JButton(text("Print", "Print…"));

  /** Captured map used by all output operations. */
  private MapPrintDocument document;

  /** Current valid page settings. */
  private MapPrintLayout layout;

  /** Whether capture or output is in progress. */
  private boolean working = true;

  private MapPrintDlg(NodusMapPanel panel, String projectName, String projectFolder,
      boolean landscape) {
    super(SwingUtilities.getWindowAncestor(panel), text("Print_map", "Print map"),
        Dialog.ModalityType.APPLICATION_MODAL);
    this.projectName = projectName;
    this.projectFolder = projectFolder;
    paper.setSelectedIndex(2);
    orientation.setSelectedIndex(landscape ? 1 : 0);

    JPanel content = new JPanel(new BorderLayout(12, 12));
    content.setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
    content.add(preview, BorderLayout.CENTER);
    content.add(settingsPanel(), BorderLayout.EAST);
    JPanel buttons = new JPanel(new FlowLayout(FlowLayout.TRAILING, 8, 0));
    buttons.add(close);
    buttons.add(save);
    buttons.add(print);
    JPanel footer = new JPanel(new BorderLayout(8, 0));
    footer.add(status, BorderLayout.CENTER);
    footer.add(buttons, BorderLayout.EAST);
    content.add(footer, BorderLayout.SOUTH);
    setContentPane(content);

    paper.addActionListener(event -> updateLayout());
    orientation.addActionListener(event -> updateLayout());
    for (JSpinner spinner :
        new JSpinner[] {leftMargin, topMargin, rightMargin, bottomMargin, size}) {
      spinner.addChangeListener(event -> updateLayout());
    }
    center.addActionListener(event -> updateLayout());
    preview.addPropertyChangeListener(MapPrintPreview.READY_PROPERTY, event -> updateButtons());
    close.addActionListener(event -> dispose());
    getRootPane().registerKeyboardAction(
        event -> close.doClick(0),
        KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
    save.addActionListener(event -> savePdf());
    print.addActionListener(event -> printMap());
    getRootPane().setDefaultButton(print);

    updateLayout();
    setWorking(true, text("Preparing_preview", "Preparing preview…"));
    pack();
    setMinimumSize(new Dimension(620, 420));
    setLocationRelativeTo(panel);
  }

  /**
   * Opens a modal print preview for the active project.
   *
   * @param panel the Nodus map panel
   */
  public static void showDialog(NodusMapPanel panel) {
    NodusProject project = panel.getNodusProject();
    if (project == null || !project.isOpen() || panel.isBusy()) {
      return;
    }
    Projection projection = panel.getMapBean().getProjection().makeClone();
    Layer[] layers = panel.getLayerHandler().getLayers().clone();
    String name = project.getLocalProperty(NodusC.PROP_PROJECT_DOTNAME, "map");
    String folder = project.getLocalProperty(NodusC.PROP_PROJECT_DOTPATH);
    MapPrintDlg dialog =
        new MapPrintDlg(panel, name, folder, projection.getWidth() > projection.getHeight());
    dialog.capture(layers, projection, panel.getMapBean().getBackground());
    dialog.setVisible(true);
  }

  private JPanel settingsPanel() {
    JPanel settings = new JPanel(new GridBagLayout());
    settings.setBorder(BorderFactory.createTitledBorder(text("Page_setup", "Page setup")));
    addSetting(settings, 0, text("Paper_size", "Paper size"), paper);
    addSetting(settings, 1, text("Orientation", "Orientation"), orientation);
    addSetting(settings, 2, text("Left_margin", "Left margin (mm)"), leftMargin);
    addSetting(settings, 3, text("Top_margin", "Top margin (mm)"), topMargin);
    addSetting(settings, 4, text("Right_margin", "Right margin (mm)"), rightMargin);
    addSetting(settings, 5, text("Bottom_margin", "Bottom margin (mm)"), bottomMargin);
    addSetting(settings, 6, text("Map_size", "Map size (% of fit)"), size);
    GridBagConstraints cell = new GridBagConstraints();
    cell.gridx = 0;
    cell.gridy = 7;
    cell.gridwidth = 2;
    cell.insets = new Insets(8, 6, 4, 6);
    cell.anchor = GridBagConstraints.LINE_START;
    settings.add(center, cell);
    cell.gridy = 8;
    cell.weighty = 1;
    settings.add(new JPanel(), cell);
    return settings;
  }

  private static void addSetting(JPanel panel, int row, String name, JComponent control) {
    JLabel label = new JLabel(name);
    label.setLabelFor(control);
    GridBagConstraints cell = new GridBagConstraints();
    cell.gridx = 0;
    cell.gridy = row;
    cell.insets = new Insets(5, 6, 5, 6);
    cell.anchor = GridBagConstraints.LINE_START;
    panel.add(label, cell);
    cell.gridx = 1;
    cell.fill = GridBagConstraints.HORIZONTAL;
    cell.weightx = 1;
    panel.add(control, cell);
  }

  private static JSpinner marginSpinner() {
    JSpinner spinner = new JSpinner(new SpinnerNumberModel(10, 0, 500, 1));
    ((JSpinner.DefaultEditor) spinner.getEditor()).getTextField().setColumns(4);
    return spinner;
  }

  private static int value(JSpinner spinner) {
    return ((Number) spinner.getValue()).intValue();
  }

  private PaperSize paperSize() {
    return (PaperSize) paper.getSelectedItem();
  }

  private void updateLayout() {
    try {
      MapPrintLayout.Margins margins = new MapPrintLayout.Margins(
          value(leftMargin), value(topMargin), value(rightMargin), value(bottomMargin));
      PageFormat page = MapPrintLayout.pageFormat(
          paperSize().media(), orientation.getSelectedIndex() == 1, margins);
      layout = new MapPrintLayout(page, value(size), center.isSelected());
    } catch (IllegalArgumentException invalid) {
      layout = null;
    }
    preview.setPreview(document, layout);
    if (!working) {
      status.setText(layout == null
          ? text("Invalid_margins", "Margins must leave a printable area.") : " ");
    }
    updateButtons();
  }

  private void updateButtons() {
    close.setEnabled(!working);
    boolean ready = !working && document != null && layout != null && preview.isReady();
    save.setEnabled(ready);
    print.setEnabled(ready);
  }

  private void setWorking(boolean busy, String message) {
    working = busy;
    status.setText(message);
    setDefaultCloseOperation(busy ? DO_NOTHING_ON_CLOSE : DISPOSE_ON_CLOSE);
    for (JComponent control : new JComponent[] {
        paper, orientation, leftMargin, topMargin, rightMargin, bottomMargin, size, center}) {
      control.setEnabled(!busy);
    }
    updateButtons();
  }

  private void capture(Layer[] layers, Projection projection, Color background) {
    new SwingWorker<MapPrintDocument, Void>() {
      @Override
      protected MapPrintDocument doInBackground() throws Exception {
        return MapPrintDocument.capture(layers, projection, background);
      }

      @Override
      protected void done() {
        try {
          document = get();
          setWorking(false, " ");
          updateLayout();
        } catch (Exception failure) {
          showFailure(failure);
          dispose();
        }
      }
    }.execute();
  }

  private void savePdf() {
    JFileChooser chooser = new JFileChooser(projectFolder);
    chooser.setDialogTitle(text("Save_PDF", "Save PDF…"));
    chooser.setFileFilter(new FileNameExtensionFilter("PDF (*.pdf)", "pdf"));
    chooser.setSelectedFile(new File(chooser.getCurrentDirectory(), projectName + ".pdf"));
    if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) {
      return;
    }
    Path target = chooser.getSelectedFile().toPath().toAbsolutePath();
    if (!target.toString().toLowerCase(Locale.ROOT).endsWith(".pdf")) {
      target = Path.of(target + ".pdf");
    }
    if (Files.exists(target) && JOptionPane.showConfirmDialog(this,
        text("Replace_file", "Replace the existing file?") + "\n" + target,
        getTitle(), JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) {
      return;
    }
    Path destination = target;
    MapPrintLayout selected = layout;
    runOutput(text("Saving_PDF", "Saving PDF…"), text("PDF_saved", "PDF saved."),
        () -> document.savePdf(destination, projectName, selected));
  }

  private void printMap() {
    try {
      PrinterJob job = PrinterJob.getPrinterJob();
      if (PrinterJob.lookupPrintServices().length == 0) {
        JOptionPane.showMessageDialog(this,
            text("No_printer", "No printer is available. You can save the map as a PDF."),
            getTitle(), JOptionPane.INFORMATION_MESSAGE);
        return;
      }
      job.setJobName(projectName);
      MapPrintLayout requested = layout;
      job.setPageable(book(requested));
      PrintRequestAttributeSet attributes = printAttributes(requested);
      if (!job.printDialog(attributes)) {
        return;
      }
      PageFormat actual = job.validatePage(job.getPageFormat(attributes));
      MapPrintLayout selected = requested.withPage(actual);
      if (!samePage(requested.page(), actual) && !confirmPrinterSettings(selected)) {
        return;
      }
      job.setPageable(book(selected));
      runOutput(text("Printing", "Preparing print job…"),
          text("Print_submitted", "Print job submitted."), () -> job.print(attributes));
    } catch (Exception failure) {
      showFailure(failure);
    }
  }

  private Book book(MapPrintLayout selected) {
    Book book = new Book();
    book.append(document.printable(selected), selected.page());
    return book;
  }

  private PrintRequestAttributeSet printAttributes(MapPrintLayout selected) {
    PageFormat page = selected.page();
    Paper sheet = page.getPaper();
    PrintRequestAttributeSet attributes = new HashPrintRequestAttributeSet();
    attributes.add(paperSize().media());
    attributes.add(page.getOrientation() == PageFormat.LANDSCAPE
        ? OrientationRequested.LANDSCAPE : OrientationRequested.PORTRAIT);
    attributes.add(new MediaPrintableArea(
        (float) (sheet.getImageableX() / 72), (float) (sheet.getImageableY() / 72),
        (float) (sheet.getImageableWidth() / 72), (float) (sheet.getImageableHeight() / 72),
        MediaPrintableArea.INCH));
    return attributes;
  }

  private static boolean samePage(PageFormat first, PageFormat second) {
    return Math.abs(first.getWidth() - second.getWidth()) < 0.5
        && Math.abs(first.getHeight() - second.getHeight()) < 0.5
        && Math.abs(first.getImageableX() - second.getImageableX()) < 0.5
        && Math.abs(first.getImageableY() - second.getImageableY()) < 0.5
        && Math.abs(first.getImageableWidth() - second.getImageableWidth()) < 0.5
        && Math.abs(first.getImageableHeight() - second.getImageableHeight()) < 0.5;
  }

  private boolean confirmPrinterSettings(MapPrintLayout selected) {
    MapPrintPreview adjusted = new MapPrintPreview();
    adjusted.setPreferredSize(new Dimension(380, 300));
    adjusted.setPreview(document, selected);
    JPanel message = new JPanel(new BorderLayout(0, 8));
    message.add(new JLabel(text("Printer_adjusted",
        "The printer changed the paper size or margins. Print this page?")), BorderLayout.NORTH);
    message.add(adjusted, BorderLayout.CENTER);
    return JOptionPane.showConfirmDialog(this, message, getTitle(), JOptionPane.OK_CANCEL_OPTION,
        JOptionPane.PLAIN_MESSAGE) == JOptionPane.OK_OPTION;
  }

  private void runOutput(String busyMessage, String doneMessage, OutputOperation operation) {
    setWorking(true, busyMessage);
    new SwingWorker<Void, Void>() {
      @Override
      protected Void doInBackground() throws Exception {
        operation.run();
        return null;
      }

      @Override
      protected void done() {
        setWorking(false, " ");
        try {
          get();
          status.setText(doneMessage);
        } catch (Exception failure) {
          if (!(failure.getCause() instanceof PrinterAbortException)) {
            showFailure(failure);
          }
        }
      }
    }.execute();
  }

  private void showFailure(Exception failure) {
    Throwable cause = failure.getCause() == null ? failure : failure.getCause();
    JOptionPane.showMessageDialog(this, cause.toString(), getTitle(), JOptionPane.ERROR_MESSAGE);
  }

  static String text(String key, String fallback) {
    return i18n.get(MapPrintDlg.class, key, fallback);
  }
}
