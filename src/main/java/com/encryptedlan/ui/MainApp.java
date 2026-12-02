package com.encryptedlan.ui;

import com.encryptedlan.config.AppConfig;
import com.encryptedlan.config.LoggingConfig;
import com.encryptedlan.contact.Contact;
import com.encryptedlan.contact.ContactService;
import com.encryptedlan.contact.ContactServiceImpl;
import com.encryptedlan.persistence.ContactRepository;
import com.encryptedlan.persistence.Database;
import com.encryptedlan.persistence.TransferRecord;
import com.encryptedlan.persistence.TransferRecordRepository;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.logging.Level;
import java.util.logging.Logger;
import javafx.stage.FileChooser;
import javafx.scene.control.ListCell;
import javafx.util.StringConverter;
// -------
import javafx.animation.Animation;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Application;
import javafx.beans.InvalidationListener;
import javafx.beans.Observable;
import javafx.beans.binding.Bindings;
import javafx.beans.property.DoubleProperty;
import javafx.beans.property.ObjectProperty;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.property.SimpleDoubleProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.ContentDisplay;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.control.Toggle;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.control.Tooltip;
import javafx.scene.input.Dragboard;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.Circle;
import javafx.scene.shape.SVGPath;
import javafx.scene.shape.StrokeLineCap;
import javafx.scene.shape.StrokeLineJoin;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.util.Duration;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Encrypted LAN File Transfer - JavaFX UI (port of the HTML prototype).
 *
 * Layout: BorderPane
 * top : identity / socket status
 * left : fixed-width (220px) navigation sidebar
 * center : StackPane holding the 4 screens (Send / Transfers / Contacts /
 * History)
 * bottom : status bar
 *
 * Stretching: TableViews use VBox.vgrow=ALWAYS + a constrained column resize
 * policy
 * with proportional column widths.
 */
public class MainApp extends Application {

    private static final Logger LOGGER = Logger.getLogger(MainApp.class.getName());
    private AppConfig config;

    // ------------------------------------------------------------------ model
    enum Direction {
        SEND, RECEIVE
    }

    enum TransferStatus {
        PENDING, AWAITING_ACCEPT, IN_PROGRESS, COMPLETED, REJECTED, FAILED, CANCELLED
    }

    record HistoryRecord(Direction direction, String contactAlias, String fileName,
            String fileSize, TransferStatus status, String date) {
    }

    static class TransferItem {
        final String id;
        final Direction direction;
        final String contactAlias;
        final String contactFp;
        final String fileName;
        final long fileSize;
        final double speedMBs;
        private final DoubleProperty bytesDone = new SimpleDoubleProperty();
        private final ObjectProperty<TransferStatus> status = new SimpleObjectProperty<>(TransferStatus.IN_PROGRESS);

        TransferItem(String id, Direction direction, String contactAlias, String contactFp,
                String fileName, long fileSize, double bytesDone, double speedMBs) {
            this.id = id;
            this.direction = direction;
            this.contactAlias = contactAlias;
            this.contactFp = contactFp;
            this.fileName = fileName;
            this.fileSize = fileSize;
            this.speedMBs = speedMBs;
            this.bytesDone.set(bytesDone);
        }

        DoubleProperty bytesDoneProperty() {
            return bytesDone;
        }

        double getBytesDone() {
            return bytesDone.get();
        }

        void setBytesDone(double v) {
            bytesDone.set(v);
        }

        ObjectProperty<TransferStatus> statusProperty() {
            return status;
        }

        TransferStatus getStatus() {
            return status.get();
        }

        void setStatus(TransferStatus s) {
            status.set(s);
        }
    }

    // ------------------------------------------------------------- icon paths
    private static final String I_LOCK = "M12 15v2m-6 4h12a2 2 0 002-2v-6a2 2 0 00-2-2H6a2 2 0 00-2 2v6a2 2 0 002 2zm10-10V7a4 4 0 00-8 0v4h8z";
    private static final String I_KEY = "M15 7a2 2 0 012 2m4 0a6 6 0 01-7.743 5.743L11 17H9v2H7v2H4a1 1 0 01-1-1v-2.586a1 1 0 01.293-.707l5.964-5.964A6 6 0 1121 9z";
    private static final String I_SEND = "M12 19l9 2-9-18-9 18 9-2zm0 0v-8";
    private static final String I_TRANSFER = "M8 7h12m0 0l-4-4m4 4l-4 4m0 6H4m0 0l4 4m-4-4l4-4";
    private static final String I_CONTACTS = "M17 20h5v-2a3 3 0 00-5.356-1.857M17 20H7m10 0v-2c0-.656-.126-1.283-.356-1.857M7 20H2v-2a3 3 0 015.356-1.857M7 20v-2c0-.656.126-1.283.356-1.857m0 0a5.002 5.002 0 019.288 0M15 7a3 3 0 11-6 0 3 3 0 016 0zm6 3a2 2 0 11-4 0 2 2 0 014 0zM7 10a2 2 0 11-4 0 2 2 0 014 0z";
    private static final String I_HISTORY = "M12 8v4l3 3m6-3a9 9 0 11-18 0 9 9 0 0118 0z";
    private static final String I_UPLOAD = "M7 16a4 4 0 01-.88-7.903A5 5 0 1115.9 6L16 6a5 5 0 011 9.9M15 13l-3-3m0 0l-3 3m3-3v12";
    private static final String I_ARROW = "M14 5l7 7m0 0l-7 7m7-7H3";
    private static final String I_TRASH = "M19 7l-.867 12.142A2 2 0 0116.138 21H7.862a2 2 0 01-1.995-1.858L5 7m5 4v6m4-6v6m1-10V4a1 1 0 00-1-1h-4a1 1 0 00-1 1v3M4 7h16";
    private static final String I_WARN = "M12 9v2m0 4h.01m-6.938 4h13.856c1.54 0 2.502-1.667 1.732-3L13.732 4c-.77-1.333-2.694-1.333-3.464 0L3.34 16c-.77 1.333.192 3 1.732 3z";
    private static final String I_SHIELD = "M9 12l2 2 4-4m5.618-4.016A11.955 11.955 0 0112 2.944a11.955 11.955 0 01-8.618 3.04A12.02 12.02 0 003 9c0 5.591 3.824 10.29 9 11.622 5.176-1.332 9-6.03 9-11.622 0-1.042-.133-2.052-.382-3.016z";

    // ------------------------------------------------------------------ state
    private Stage stage;
    // on a maintenent les vrais contacts
    private final ObservableList<Contact> contacts = FXCollections.observableArrayList();

    private ContactService contactService;
    private TransferRecordRepository historyRepository;

    /**
     * Extractor => list fires change events when a transfer's status changes
     * (drives the badge).
     */
    private final ObservableList<TransferItem> transfers = FXCollections.observableArrayList(
            t -> new Observable[] { t.statusProperty() });

    private final ObservableList<HistoryRecord> history = FXCollections.observableArrayList();
    // Prototype events are visible for this session only, never written to the audit database.
    private final List<HistoryRecord> simulatedHistory = new java.util.ArrayList<>();

    private String selectedFileName = "annual_report_confidential.pdf";
    private long selectedFileSize = (long) (14.2 * 1024 * 1024);

    // UI references
    private final Map<String, Node> screens = new LinkedHashMap<>();
    private final Map<String, ToggleButton> navButtons = new LinkedHashMap<>();
    private ComboBox<Contact> contactCombo;
    private Label recipientFp;
    private Label dropTitle;
    private Label dropSub;
    private GridPane contactsGrid;

    // ============================================================ application
    @Override
    public void start(Stage primaryStage) {
        this.stage = primaryStage;

        config = AppConfig.load();
        LoggingConfig.configure(config);
        LOGGER.info("Application starting.");

        // 1. Initialiser la base de données SQLite
        try {
            Database database = new Database(
                    config.getDatabasePath());

            database.initialize();

            // 2. Créer le repository
            ContactRepository contactRepository = new ContactRepository(database);

            // 3. Créer le service
            contactService = new ContactServiceImpl(contactRepository);

            // 4. Charger les contacts depuis SQLite
            contacts.setAll(contactService.list());
            historyRepository = new TransferRecordRepository(database);
            reloadHistory();
            LOGGER.info("Database initialized successfully.");

        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, "Unable to initialize the database.", e);
            throw new IllegalStateException(
                    "Impossible d'initialiser la base de données", e);
        }

        // Construction de l'interface
        BorderPane root = new BorderPane();
        root.setTop(buildTopBar());
        root.setLeft(buildSidebar());
        root.setCenter(buildCenter());
        root.setBottom(buildStatusBar());

        Scene scene = new Scene(root, 1050, 700);
        addCss(scene);

        stage.setTitle("Encrypted LAN File Transfer Client");
        stage.setMinWidth(900);
        stage.setMinHeight(600);
        stage.setScene(scene);
        stage.show();

        navButtons.get("send").setSelected(true);
        LOGGER.info("Application started successfully.");
    }

    private void addCss(Scene scene) {
        scene.getStylesheets().add(getClass().getResource("app.css").toExternalForm());
    }

    // ================================================================ top bar
    private Node buildTopBar() {
        HBox bar = new HBox(12);
        bar.getStyleClass().add("top-bar");
        bar.setAlignment(Pos.CENTER_LEFT);

        StackPane tile = new StackPane(icon(I_LOCK, "#818cf8", 18));
        tile.getStyleClass().add("icon-tile");
        tile.setMinSize(32, 32);
        tile.setPrefSize(32, 32);
        tile.setMaxSize(32, 32);

        Label title = lbl("Encrypted LAN File Transfer", "app-title");
        Label stack = badge("JavaFX 21 + MVVM", "indigo");

        Button simulate = new Button("Simulate Incoming LAN File");
        simulate.getStyleClass().addAll("btn", "btn-amber");
        simulate.setOnAction(e -> simulateIncoming());

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        Circle dot = new Circle(4, Color.web("#94a3b8"));
        HBox socket = pill(dot, lbl("Configured port:", "muted", "small"),
                lbl(String.valueOf(config.getNetworkPort()), "mono", "text-slate", "small"));

        Label fpValue = lbl("SHA256:7f4a...9b12", "mono", "text-indigo", "small");
        fpValue.setStyle("-fx-font-weight: bold;");
        HBox fp = pill(icon(I_KEY, "#818cf8", 14), lbl("My Fingerprint:", "muted", "small"), fpValue);
        Tooltip.install(fp, new Tooltip("Your RSA-3072 Public Key SHA-256 Fingerprint"));

        bar.getChildren().addAll(tile, title, stack, simulate, spacer, socket, fp);
        return bar;
    }

    private HBox pill(Node... children) {
        HBox box = new HBox(8, children);
        box.getStyleClass().add("pill");
        box.setAlignment(Pos.CENTER_LEFT);
        return box;
    }

    // ================================================================ sidebar
    private Node buildSidebar() {
        VBox side = new VBox(4);
        side.getStyleClass().add("sidebar");
        side.setPrefWidth(220);
        side.setMinWidth(220);
        side.setMaxWidth(220);

        Label navLabel = lbl("NAVIGATION", "section-label");
        navLabel.setPadding(new Insets(8, 12, 8, 12));

        ToggleGroup group = new ToggleGroup();
        ToggleButton bSend = navItem(group, "send", "Send File", I_SEND, "#818cf8", null);

        Label transfersBadge = badge("0", "indigo");
        transfersBadge.textProperty().bind(Bindings.createStringBinding(
                () -> String.valueOf(transfers.stream().filter(t -> isInFlight(t.getStatus())).count()), transfers));
        ToggleButton bTransfers = navItem(group, "transfers", "Active Transfers", I_TRANSFER, "#34d399",
                transfersBadge);

        Label contactsBadge = badge("0", "slate");
        contactsBadge.textProperty().bind(Bindings.size(contacts).asString());
        ToggleButton bContacts = navItem(group, "contacts", "Known Contacts", I_CONTACTS, "#22d3ee", contactsBadge);

        ToggleButton bHistory = navItem(group, "history", "Transfer History", I_HISTORY, "#fbbf24", null);

        // Always keep one item selected + switch screen
        group.selectedToggleProperty().addListener((obs, old, now) -> {
            if (now == null) {
                if (old != null)
                    old.setSelected(true);
                return;
            }
            showScreen((String) now.getUserData());
        });

        Region grow = new Region();
        VBox.setVgrow(grow, Priority.ALWAYS);

        VBox security = new VBox(8);
        security.getStyleClass().add("security-box");
        security.getChildren().addAll(
                kvRow("Cipher Suite:", "AES-256-GCM", "text-emerald"),
                kvRow("Key Wrapping:", "RSA-OAEP 3072", "text-indigo"),
                kvRow("Auth Signature:", "SHA256withRSA", "text-cyan"));
        Circle ok = new Circle(3, Color.web("#94a3b8"));
        HBox listener = new HBox(6, ok, lbl("Peer listener not started", "text-soft", "tiny"));
        listener.setAlignment(Pos.CENTER_LEFT);
        listener.getStyleClass().add("divider");
        security.getChildren().add(listener);

        side.getChildren().addAll(navLabel, bSend, bTransfers, bContacts, bHistory, grow, security);
        return side;
    }

    private ToggleButton navItem(ToggleGroup group, String key, String text, String iconPath, String color,
            Label badge) {
        ToggleButton btn = new ToggleButton();
        btn.getStyleClass().add("nav-item");
        btn.setToggleGroup(group);
        btn.setUserData(key);
        btn.setMaxWidth(Double.MAX_VALUE);
        btn.setAlignment(Pos.CENTER_LEFT);
        btn.setContentDisplay(ContentDisplay.GRAPHIC_ONLY);

        HBox row = new HBox(12, icon(iconPath, color, 16), lbl(text));
        row.setAlignment(Pos.CENTER_LEFT);
        if (badge != null) {
            Region sp = new Region();
            HBox.setHgrow(sp, Priority.ALWAYS);
            row.getChildren().addAll(sp, badge);
        }
        row.prefWidthProperty().bind(btn.widthProperty().subtract(26)); // stretch inside the button
        btn.setGraphic(row);

        navButtons.put(key, btn);
        return btn;
    }

    private HBox kvRow(String k, String v, String valueClass) {
        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);
        HBox row = new HBox(lbl(k, "muted", "small"), sp, lbl(v, "mono", valueClass, "small"));
        row.setAlignment(Pos.CENTER_LEFT);
        return row;
    }

    // ================================================================= center
    private Node buildCenter() {
        StackPane center = new StackPane();
        screens.put("send", buildSendScreen());
        screens.put("transfers", buildTransfersScreen());
        screens.put("contacts", buildContactsScreen());
        screens.put("history", buildHistoryScreen());
        center.getChildren().addAll(screens.values());
        screens.values().forEach(n -> {
            n.setVisible(false);
            n.setManaged(false);
        });
        return center;
    }

    private void showScreen(String key) {
        if ("history".equals(key)) {
            try {
                reloadHistory();
            } catch (SQLException ex) {
                showHistoryError("Unable to load transfer history", ex);
            }
        }
        screens.forEach((k, node) -> {
            boolean on = k.equals(key);
            node.setVisible(on);
            node.setManaged(on);
        });
    }

    private void selectScreen(String key) {
        navButtons.get(key).setSelected(true);
    }

    /**
     * Wraps content in a ScrollPane that always fits the viewport width
     * (stretching).
     */
    private ScrollPane scrollable(Node content, double maxWidth) {
        StackPane holder = new StackPane(content);
        holder.setAlignment(Pos.TOP_CENTER);
        holder.setPadding(new Insets(24));
        if (content instanceof Region r && maxWidth > 0)
            r.setMaxWidth(maxWidth);
        ScrollPane sp = new ScrollPane(holder);
        sp.setFitToWidth(true);
        sp.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        return sp;
    }

    private VBox header(String title, String tag, String tagVariant, String subtitle) {
        HBox line = new HBox(8, lbl(title, "screen-title"), badge(tag, tagVariant));
        line.setAlignment(Pos.CENTER_LEFT);
        Label sub = lbl(subtitle, "muted", "small");
        sub.setWrapText(true);
        return new VBox(2, line, sub);
    }

    private HBox headerWithAction(VBox header, Node action) {
        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);
        HBox row = new HBox(12, header, sp, action);
        row.setAlignment(Pos.CENTER_LEFT);
        return row;
    }

    // ============================================================ SCREEN: SEND
    private Node buildSendScreen() {
        VBox box = new VBox(20);
        box.getChildren().add(header("Send Encrypted File", "F02 \u2022 F03", "indigo",
                "Select a destination contact and payload. Data is framed in 64 KiB chunks with a fresh AES-GCM session key."));

        // Drop zone
        VBox drop = new VBox(8);
        drop.getStyleClass().add("drop-zone");
        drop.setAlignment(Pos.CENTER);
        StackPane dropIcon = new StackPane(icon(I_UPLOAD, "#818cf8", 24));
        dropIcon.getStyleClass().add("drop-icon");
        dropIcon.setMinSize(48, 48);
        dropIcon.setPrefSize(48, 48);
        dropIcon.setMaxSize(48, 48);
        dropTitle = lbl("Drag and drop file here, or click to browse disk", "text-slate");
        dropTitle.setStyle("-fx-font-size: 14px; -fx-font-weight: bold;");
        dropSub = lbl("Chunked streaming handles files from 100 KB to 50+ GB without heap memory blowup", "text-soft",
                "small");
        dropSub.setWrapText(true);
        drop.getChildren().addAll(dropIcon, dropTitle, dropSub);

        drop.setOnMouseClicked(e -> {
            File f = new FileChooser().showOpenDialog(stage);
            if (f != null)
                fileSelected(f.getName(), f.length());
        });
        drop.setOnDragOver(e -> {
            if (e.getDragboard().hasFiles())
                e.acceptTransferModes(TransferMode.COPY);
            e.consume();
        });
        drop.setOnDragDropped(e -> {
            Dragboard db = e.getDragboard();
            boolean ok = db.hasFiles() && !db.getFiles().isEmpty();
            if (ok) {
                File f = db.getFiles().get(0);
                fileSelected(f.getName(), f.length());
            }
            e.setDropCompleted(ok);
            e.consume();
        });

        // Contact selector card
        contactCombo = new ComboBox<>(contacts);
        contactCombo.setConverter(new StringConverter<>() {
            @Override
            public String toString(Contact c) {
                return c == null ? "" : c.alias();
            }

            @Override
            public Contact fromString(String string) {
                return null;
            }
        });

        contactCombo.setCellFactory(list -> new ListCell<>() {
            @Override
            protected void updateItem(Contact c, boolean empty) {
                super.updateItem(c, empty);
                setText(empty || c == null ? null : c.alias());
            }
        });

        contactCombo.setButtonCell(new ListCell<>() {
            @Override
            protected void updateItem(Contact c, boolean empty) {
                super.updateItem(c, empty);
                setText(empty || c == null ? null : c.alias());
            }
        });
        contactCombo.setMaxWidth(Double.MAX_VALUE);
        recipientFp = lbl("Fingerprint: Select contact...", "mono", "fp-box", "fp-box-soft");
        recipientFp.setMaxWidth(Double.MAX_VALUE);
        contactCombo.getSelectionModel().selectedItemProperty().addListener((o, a, c) -> {
            recipientFp
                    .setText(c == null ? "Fingerprint: Select contact..." : "Target Fingerprint: " + c.fingerprint());
        });
        contacts.addListener((javafx.collections.ListChangeListener<Contact>) ch -> {
            if (contactCombo.getSelectionModel().isEmpty() && !contacts.isEmpty())
                contactCombo.getSelectionModel().selectFirst();
        });
        contactCombo.getSelectionModel().selectFirst();

        VBox contactCard = card(lbl("Destination Contact (Peer)", "card-title"), contactCombo, recipientFp);

        // Security card
        VBox securityCard = card(lbl("Transfer Security Guarantee", "card-title"),
                checkRow("Fresh ephemeral 256-bit AES key wrapped via RSA-OAEP"),
                checkRow("TransferHeader signed with local RSA Private Key"),
                checkRow("Associated Data (AAD) prevents chunk reordering"));

        HBox grid = new HBox(16, contactCard, securityCard);
        for (VBox c : List.of(contactCard, securityCard)) {
            c.setPrefWidth(100);
            c.setMaxWidth(Double.MAX_VALUE);
            HBox.setHgrow(c, Priority.ALWAYS);
        }

        // Actions
        Button sample = new Button("Load Sample 480 MB Dataset");
        sample.getStyleClass().addAll("btn", "btn-secondary");
        sample.setOnAction(e -> fileSelected("large_lan_dataset_480mb.raw", 480L * 1024 * 1024));

        Button start = new Button("Transmit Over LAN");
        start.getStyleClass().addAll("btn", "btn-primary");
        start.setGraphic(icon(I_ARROW, "#ffffff", 16));
        start.setContentDisplay(ContentDisplay.RIGHT);
        start.setGraphicTextGap(8);
        start.setOnAction(e -> startTransfer());

        HBox actions = new HBox(12, sample, start);
        actions.setAlignment(Pos.CENTER_RIGHT);
        actions.setPadding(new Insets(8, 0, 0, 0));

        box.getChildren().addAll(drop, grid, actions);
        return scrollable(box, 900);
    }

    private HBox checkRow(String text) {
        Label check = lbl("\u2713", "text-emerald");
        check.setStyle("-fx-font-weight: bold;");
        Label l = lbl(text, "text-soft", "small");
        l.setWrapText(true);
        HBox row = new HBox(6, check, l);
        row.setAlignment(Pos.TOP_LEFT);
        return row;
    }

    private VBox card(Node... children) {
        VBox v = new VBox(10, children);
        v.getStyleClass().add("card");
        return v;
    }

    private void fileSelected(String name, long size) {
        selectedFileName = name;
        selectedFileSize = size;
        dropTitle.setText("Selected: " + name);
        dropTitle.getStyleClass().setAll("label", "text-emerald");
        dropSub.setText(String.format(Locale.ROOT, "%.2f MB \u2022 Ready for AES-GCM encryption", size / 1048576.0));
    }

    private void startTransfer() {
        Contact c = contactCombo.getValue();

        if (c == null) {
            Alert alert = new Alert(Alert.AlertType.WARNING);
            alert.setTitle("No Contact Selected");
            alert.setHeaderText("No destination contact");
            alert.setContentText("Please add a contact before starting a transfer.");
            alert.showAndWait();
            return;
        }

        transfers.add(0, new TransferItem(
                "trn-" + (int) (Math.random() * 9000 + 1000),
                Direction.SEND,
                c.alias(),
                c.fingerprint(),
                selectedFileName,
                selectedFileSize,
                0,
                12 + Math.random() * 6));

        selectScreen("transfers");
    }

    // ======================================================= SCREEN: TRANSFERS
    private Node buildTransfersScreen() {
        Button spawn = new Button("+ Simulate Concurrent Transfer");
        spawn.getStyleClass().addAll("btn", "btn-secondary");
        spawn.setOnAction(e -> spawnTestTransfer());

        HBox head = headerWithAction(header("Active File Transfers", "F12 \u2022 F13 Concurrent", "emerald",
                "ExecutorService worker threads throttle UI updates via Platform.runLater (~10 Hz)."), spawn);

        TableView<TransferItem> table = new TableView<>(transfers);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_ALL_COLUMNS);
        table.setPlaceholder(new Label("No active transfers in progress. Choose a file from the Send screen."));
        table.setFixedCellSize(56);

        addCol(table, rowCol("DIR", DirCell::new), 0.08);
        addCol(table, rowCol("FILE / SIZE", FileCell::new), 0.24);
        addCol(table, rowCol("CONTACT", ContactCell::new), 0.18);
        addCol(table, rowCol("PROGRESS / SPEED", ProgressCell::new), 0.28);
        addCol(table, rowCol("STATUS", StatusCell::new), 0.13);
        addCol(table, rowCol("ACTIONS", ActionCell::new), 0.09);

        VBox.setVgrow(table, Priority.ALWAYS); // <- stretch vertically
        VBox box = new VBox(16, head, table);
        box.setPadding(new Insets(24));
        return box;
    }

    private void spawnTestTransfer() {

        // Vérifier qu'il existe au moins un contact
        if (contacts.isEmpty()) {
            Alert alert = new Alert(Alert.AlertType.WARNING);
            alert.setTitle("No Contacts");
            alert.setHeaderText("No contact available");
            alert.setContentText("Please add a contact before simulating a transfer.");
            alert.showAndWait();
            return;
        }

        Contact c = contacts.get((int) (Math.random() * contacts.size()));

        String[] names = {
                "dataset_eval.bin",
                "video_demo_1080p.mkv",
                "disk_clone.img",
                "weights.pt"
        };

        transfers.add(0, new TransferItem(
                "trn-" + (int) (Math.random() * 9000 + 1000),
                Math.random() > 0.5 ? Direction.SEND : Direction.RECEIVE,
                c.alias(),
                c.fingerprint(),
                names[(int) (Math.random() * names.length)],
                (long) ((80 + Math.random() * 300) * 1048576),
                0,
                9 + Math.random() * 8));
    }

    private void cancelTransfer(TransferItem t) {
        if (t.getStatus() != TransferStatus.IN_PROGRESS)
            return;
        t.setStatus(TransferStatus.CANCELLED);
        addSimulatedHistory(new HistoryRecord(t.direction, t.contactAlias, t.fileName,
                fmtMb(t.fileSize) + " MB", TransferStatus.CANCELLED, "Simulated - just now"));
    }

    // --- Table cells bound to TransferItem properties (live updates) ---
    private abstract class RowCell extends TableCell<TransferItem, TransferItem> {
        private TransferItem current;
        private Node node;
        private final InvalidationListener listener = o -> {
            if (current != null)
                refresh(current);
        };

        protected abstract Node build();

        protected abstract void refresh(TransferItem t);

        @Override
        protected void updateItem(TransferItem item, boolean empty) {
            super.updateItem(item, empty);
            if (current != null) {
                current.statusProperty().removeListener(listener);
                current.bytesDoneProperty().removeListener(listener);
                current = null;
            }
            if (empty || item == null) {
                setGraphic(null);
                return;
            }
            if (node == null)
                node = build();
            current = item;
            item.statusProperty().addListener(listener);
            item.bytesDoneProperty().addListener(listener);
            refresh(item);
            setGraphic(node);
        }
    }

    private class DirCell extends RowCell {
        private final Label l = new Label();

        @Override
        protected Node build() {
            return l;
        }

        @Override
        protected void refresh(TransferItem t) {
            dirBadge(l, t.direction);
        }
    }

    private class FileCell extends RowCell {
        private final Label name = lbl("", "text-slate");
        private final Label size = lbl("", "mono", "muted", "small");
        private final VBox box = new VBox(2, name, size);

        @Override
        protected Node build() {
            name.setStyle("-fx-font-weight: bold;");
            return box;
        }

        @Override
        protected void refresh(TransferItem t) {
            name.setText(t.fileName);
            name.setTooltip(new Tooltip(t.fileName));
            size.setText(fmtMb(t.fileSize) + " MB");
        }
    }

    private class ContactCell extends RowCell {
        private final Label alias = lbl("", "text-soft");
        private final Label fp = lbl("", "mono", "text-soft", "tiny");
        private final VBox box = new VBox(2, alias, fp);

        @Override
        protected Node build() {
            alias.setStyle("-fx-font-weight: bold;");
            return box;
        }

        @Override
        protected void refresh(TransferItem t) {
            alias.setText(t.contactAlias);
            fp.setText(t.contactFp);
        }
    }

    private class ProgressCell extends RowCell {
        private final Label info = lbl("", "mono", "text-soft", "small");
        private final Label speed = lbl("", "mono", "muted", "tiny");
        private final ProgressBar bar = new ProgressBar(0);
        private final VBox box;

        ProgressCell() {
            Region sp = new Region();
            HBox.setHgrow(sp, Priority.ALWAYS);
            HBox top = new HBox(info, sp, speed);
            bar.setMaxWidth(Double.MAX_VALUE);
            bar.setPrefHeight(10);
            box = new VBox(4, top, bar);
            box.setFillWidth(true);
        }

        @Override
        protected Node build() {
            return box;
        }

        @Override
        protected void refresh(TransferItem t) {
            double p = Math.min(1.0, t.getBytesDone() / t.fileSize);
            info.setText(String.format(Locale.ROOT, "%d%% (%s / %s MB)", Math.round(p * 100),
                    fmtMb(t.getBytesDone()), fmtMb(t.fileSize)));
            speed.setText(t.getStatus() == TransferStatus.IN_PROGRESS
                    ? String.format(Locale.ROOT, "%.1f MB/s", t.speedMBs)
                    : "--");
            bar.setProgress(p);
            if (t.getStatus() == TransferStatus.COMPLETED) {
                if (!bar.getStyleClass().contains("done"))
                    bar.getStyleClass().add("done");
            } else
                bar.getStyleClass().remove("done");
        }
    }

    private class StatusCell extends RowCell {
        private final Label l = new Label();

        @Override
        protected Node build() {
            return l;
        }

        @Override
        protected void refresh(TransferItem t) {
            l.setText(t.getStatus().name());
            setBadge(l, statusVariant(t.getStatus()));
        }
    }

    private class ActionCell extends RowCell {
        private final Hyperlink cancel = new Hyperlink("Cancel");
        private final Label dash = lbl("\u2014", "muted");
        private final StackPane box = new StackPane(cancel, dash);
        private TransferItem item;

        ActionCell() {
            cancel.getStyleClass().add("cancel");
            cancel.setOnAction(e -> {
                if (item != null)
                    cancelTransfer(item);
            });
            box.setAlignment(Pos.CENTER_RIGHT);
        }

        @Override
        protected Node build() {
            return box;
        }

        @Override
        protected void refresh(TransferItem t) {
            item = t;
            boolean running = t.getStatus() == TransferStatus.IN_PROGRESS;
            cancel.setVisible(running);
            dash.setVisible(!running);
        }
    }

    private TableColumn<TransferItem, TransferItem> rowCol(String title,
            Supplier<TableCell<TransferItem, TransferItem>> cell) {
        TableColumn<TransferItem, TransferItem> c = new TableColumn<>(title);
        c.setCellValueFactory(cd -> new ReadOnlyObjectWrapper<>(cd.getValue()));
        c.setCellFactory(col -> cell.get());
        return c;
    }

    /**
     * Proportional column width: column width = table width * pct (keeps the table
     * stretched).
     */
    private <S> void addCol(TableView<S> table, TableColumn<S, ?> col, double pct) {
        col.prefWidthProperty().bind(table.widthProperty().multiply(pct));
        col.setSortable(false);
        col.setReorderable(false);
        table.getColumns().add(col);
    }

    // ======================================================== SCREEN: CONTACTS
    private Node buildContactsScreen() {
        Button add = new Button("+ Add Peer Contact");
        add.getStyleClass().addAll("btn", "btn-primary");
        add.setStyle("-fx-padding: 6 12;");
        add.setOnAction(e -> showAddContactDialog());

        HBox head = headerWithAction(header("Contact Book & Peer Identities", "F08 \u2022 F09 \u2022 F10", "cyan",
                "Peers are cryptographically identified by public key fingerprint, not DHCP IP address."), add);

        contactsGrid = new GridPane();
        contactsGrid.setHgap(16);
        contactsGrid.setVgap(16);
        for (int i = 0; i < 2; i++) {
            ColumnConstraints cc = new ColumnConstraints();
            cc.setPercentWidth(50);
            cc.setHgrow(Priority.ALWAYS);
            contactsGrid.getColumnConstraints().add(cc);
        }
        contacts.addListener((javafx.collections.ListChangeListener<Contact>) ch -> rebuildContactCards());
        rebuildContactCards();

        VBox box = new VBox(16, head, contactsGrid);
        return scrollable(box, 0);
    }

    private void rebuildContactCards() {
        contactsGrid.getChildren().clear();
        int i = 0;
        for (Contact c : contacts) {
            contactsGrid.add(contactCard(c), i % 2, i / 2);
            i++;
        }
    }

    private Node contactCard(Contact c) {
        Circle dot = new Circle(4, Color.web("#22d3ee"));
        Label alias = lbl(c.alias(), "text-slate");
        alias.setStyle("-fx-font-weight: bold;");

        HBox nameRow = new HBox(6, dot, alias);
        nameRow.setAlignment(Pos.CENTER_LEFT);

        VBox info = new VBox(
                2,
                nameRow,
                lbl(c.host() + ":" + c.port(), "mono", "muted", "small"));

        // Bouton Edit
        Button edit = new Button("Edit");
        edit.getStyleClass().addAll("btn", "btn-ghost");
        edit.setTooltip(new Tooltip("Edit Contact"));
        edit.setOnAction(e -> showEditContactDialog(c));

        // Bouton Delete
        Button del = new Button();
        del.getStyleClass().add("icon-btn");
        del.setGraphic(icon(I_TRASH, "#64748b", 16));
        del.setTooltip(new Tooltip("Delete Contact"));

        del.setOnAction(e -> {
            try {
                contactService.remove(c.id());
                contacts.remove(c);
            } catch (Exception ex) {
                Alert alert = new Alert(Alert.AlertType.ERROR);
                alert.setTitle("Delete Error");
                alert.setHeaderText("Unable to delete contact");
                alert.setContentText(ex.getMessage());
                alert.showAndWait();
            }
        });

        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);

        HBox top = new HBox(info, sp, edit, del);
        top.setAlignment(Pos.TOP_LEFT);
        top.setSpacing(8);

        Label fpTitle = lbl("RSA PUBLIC FINGERPRINT", "muted", "tiny");
        fpTitle.setStyle("-fx-font-weight: bold;");

        Label fp = lbl(c.fingerprint(), "mono", "fp-box");
        fp.setMaxWidth(Double.MAX_VALUE);

        Circle ok = new Circle(3, Color.web("#34d399"));
        HBox reach = new HBox(
                4, ok, lbl("Reachable", "text-emerald", "tiny"));
        reach.setAlignment(Pos.CENTER_LEFT);

        Hyperlink send = new Hyperlink("Send File \u2192");
        send.setOnAction(e -> {
            contactCombo.getSelectionModel().select(c);
            selectScreen("send");
        });

        Region sp2 = new Region();
        HBox.setHgrow(sp2, Priority.ALWAYS);

        HBox footer = new HBox(reach, sp2, send);
        footer.setAlignment(Pos.CENTER_LEFT);
        footer.getStyleClass().add("divider");

        VBox card = card(top, new VBox(4, fpTitle, fp), footer);
        card.setMaxWidth(Double.MAX_VALUE);

        return card;
    }

    private void showEditContactDialog(Contact c) {
        Stage d = new Stage();
        d.initOwner(stage);
        d.initModality(Modality.APPLICATION_MODAL);
        d.setTitle("Edit Contact");
        d.setResizable(false);

        TextField alias = new TextField(c.alias());
        TextField host = new TextField(c.host());
        TextField port = new TextField(String.valueOf(c.port()));

        Label error = lbl("", "text-rose", "small");

        Button cancel = new Button("Cancel");
        cancel.getStyleClass().addAll("btn", "btn-ghost");
        cancel.setOnAction(e -> d.close());

        Button save = new Button("Save Changes");
        save.getStyleClass().addAll("btn", "btn-primary");

        save.setOnAction(e -> {
            int p;

            try {
                p = Integer.parseInt(port.getText().trim());
            } catch (NumberFormatException ex) {
                p = -1;
            }

            if (alias.getText().isBlank()
                    || host.getText().isBlank()
                    || p < 1 || p > 65535) {
                error.setText("Please enter valid information.");
                return;
            }

            try {
                Contact updated = contactService.update(
                        c.id(),
                        alias.getText().trim(),
                        host.getText().trim(),
                        p);

                int index = contacts.indexOf(c);

                if (index >= 0) {
                    contacts.set(index, updated);
                }

                d.close();

            } catch (Exception ex) {
                error.setText("Update failed: " + ex.getMessage());
            }
        });

        HBox buttons = new HBox(8, cancel, save);
        buttons.setAlignment(Pos.CENTER_RIGHT);

        VBox root = new VBox(
                12,
                lbl("Edit Contact", "dialog-title"),
                new VBox(4, lbl("Peer Alias / Name", "text-soft"), alias),
                new VBox(4, lbl("LAN IP Address", "text-soft"), host),
                new VBox(4, lbl("Port", "text-soft"), port),
                error,
                buttons);

        root.getStyleClass().add("dialog-root");
        root.setPadding(new Insets(24));

        Scene s = new Scene(root, 400, 350);
        addCss(s);

        d.setScene(s);
        d.showAndWait();
    }

    private void showAddContactDialog() {
        Stage d = new Stage();
        d.initOwner(stage);
        d.initModality(Modality.APPLICATION_MODAL);
        d.setTitle("Add New LAN Peer Contact");
        d.setResizable(false);

        TextField alias = new TextField();
        alias.setPromptText("e.g., Bob Laptop");

        TextField host = new TextField();
        host.setPromptText("192.168.1.120");

        TextField port = new TextField("8080");
        port.setPrefWidth(80);

        TextField pubFile = new TextField();
        pubFile.setPromptText("Select a .pub file...");
        pubFile.setEditable(false);

        Button browse = new Button("Browse");
        browse.getStyleClass().addAll("btn", "btn-ghost");

        browse.setOnAction(e -> {
            FileChooser chooser = new FileChooser();
            chooser.setTitle("Select Public Key File");
            chooser.getExtensionFilters().add(
                    new FileChooser.ExtensionFilter("Public Key Files", "*.pub"));

            File selectedFile = chooser.showOpenDialog(d);

            if (selectedFile != null) {
                pubFile.setText(selectedFile.getAbsolutePath());
            }
        });

        HBox fileRow = new HBox(8, pubFile, browse);
        HBox.setHgrow(pubFile, Priority.ALWAYS);

        Label error = lbl("", "text-rose", "small");
        Label hint = lbl(
                "Select the peer's public key file (.pub).",
                "text-soft", "tiny");

        Button cancel = new Button("Cancel");
        cancel.getStyleClass().addAll("btn", "btn-ghost");
        cancel.setOnAction(e -> d.close());

        Button save = new Button("Save Contact");
        save.getStyleClass().addAll("btn", "btn-primary");
        save.setStyle("-fx-padding: 8 16;");

        save.setOnAction(e -> {
            String contactAlias = alias.getText().trim();
            String contactHost = host.getText().trim();
            String filePath = pubFile.getText().trim();

            int p;

            try {
                p = Integer.parseInt(port.getText().trim());
            } catch (NumberFormatException ex) {
                p = -1;
            }

            if (contactAlias.isBlank()
                    || contactHost.isBlank()
                    || filePath.isBlank()
                    || p < 1 || p > 65535) {

                error.setText("Please fill all fields with valid values (port 1-65535).");
                return;
            }

            try {
                Path pubPath = Path.of(filePath);

                Contact created = contactService.importFromPubFile(
                        pubPath, contactAlias, contactHost, p);

                contacts.add(created);

                d.close();

            } catch (Exception ex) {
                error.setText("Error adding contact: " + ex.getMessage());
            }
        });

        HBox buttons = new HBox(8, cancel, save);
        buttons.setAlignment(Pos.CENTER_RIGHT);

        HBox hostPort = new HBox(
                8,
                new VBox(4, lbl("LAN IP Address", "text-soft"), host),
                new VBox(4, lbl("Port", "text-soft"), port));

        HBox.setHgrow(hostPort.getChildren().get(0), Priority.ALWAYS);

        VBox root = new VBox(
                12,
                lbl("Add New LAN Peer Contact", "dialog-title"),
                new VBox(4, lbl("Peer Alias / Name", "text-soft"), alias),
                hostPort,
                new VBox(
                        4,
                        lbl("Public Key File", "text-soft"),
                        fileRow,
                        hint),
                error,
                buttons);

        root.getStyleClass().add("dialog-root");
        root.setPadding(new Insets(24));

        Scene s = new Scene(root, 440, 390);
        addCss(s);

        d.setScene(s);
        d.showAndWait();
    }

    // ========================================================= SCREEN: HISTORY
    private void addSimulatedHistory(HistoryRecord record) {
        simulatedHistory.add(0, record);
        history.add(0, record);
    }

    private void reloadHistory() throws SQLException {
        List<HistoryRecord> rows = new java.util.ArrayList<>(simulatedHistory);
        for (TransferRecord record : historyRepository.findAll()) {
            String alias = record.contactId() == null ? "Unknown / deleted contact"
                    : contacts.stream()
                            .filter(c -> c.id() == record.contactId().longValue())
                            .map(Contact::alias)
                            .findFirst().orElse("Unknown / deleted contact");
            rows.add(new HistoryRecord(
                    Direction.valueOf(record.direction().name()),
                    alias, record.fileName(), fmtMb(record.fileSize()) + " MB",
                    TransferStatus.valueOf(record.status().name()),
                    (record.completedAt() != null ? record.completedAt() : record.startedAt()).toString()));
        }
        history.setAll(rows);
    }

    private void showHistoryError(String message, SQLException ex) {
        LOGGER.log(Level.WARNING, message, ex);
        Alert alert = new Alert(Alert.AlertType.ERROR);
        alert.initOwner(stage);
        alert.setTitle("Transfer History Error");
        alert.setHeaderText(message);
        alert.setContentText("Please try again. See the application log for details.");
        alert.showAndWait();
    }

    private Node buildHistoryScreen() {
        Button clear = new Button("Clear History");
        clear.getStyleClass().addAll("btn", "btn-ghost-danger");
        clear.disableProperty().bind(Bindings.isEmpty(history));
        clear.setOnAction(e -> {
            ButtonType clearHistory = new ButtonType("Clear History", ButtonBar.ButtonData.OK_DONE);
            Alert confirmation = new Alert(Alert.AlertType.CONFIRMATION,
                    "This action cannot be undone. Your contacts and transferred files will not be deleted.",
                    ButtonType.CANCEL, clearHistory);
            confirmation.setTitle("Clear History");
            confirmation.setHeaderText("Clear all transfer history?");
            confirmation.initOwner(clear.getScene().getWindow());

            Button confirmButton = (Button) confirmation.getDialogPane().lookupButton(clearHistory);
            Button cancelButton = (Button) confirmation.getDialogPane().lookupButton(ButtonType.CANCEL);
            confirmButton.setDefaultButton(false);
            cancelButton.setDefaultButton(true);

            if (confirmation.showAndWait().filter(clearHistory::equals).isPresent()) {
                try {
                    int deleted = historyRepository.deleteAll();
                    simulatedHistory.clear();
                    history.clear();
                    LOGGER.info("Transfer history cleared: " + deleted + " persisted records.");
                } catch (SQLException ex) {
                    showHistoryError("Unable to clear transfer history", ex);
                }
            }
        });

        HBox head = headerWithAction(header("Transfer Audit History", "F14 SQLite Store", "amber",
                "Persisted transfer records and session-only simulated events."), clear);

        TableView<HistoryRecord> table = new TableView<>(history);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_ALL_COLUMNS);
        table.setPlaceholder(new Label("History is empty."));
        table.setFixedCellSize(48);

        TableColumn<HistoryRecord, HistoryRecord> dir = histCol("DIR", (cell, h) -> {
            Label l = new Label();
            dirBadge(l, h.direction());
            cell.setGraphic(l);
        });
        TableColumn<HistoryRecord, HistoryRecord> file = histCol("FILE NAME", (cell, h) -> {
            Label l = lbl(h.fileName(), "text-slate");
            l.setStyle("-fx-font-weight: bold;");
            cell.setGraphic(l);
        });
        TableColumn<HistoryRecord, HistoryRecord> contact = histCol("CONTACT", (cell, h) -> {
            Label l = lbl(h.contactAlias(), "text-soft");
            l.setStyle("-fx-font-weight: bold;");
            cell.setGraphic(l);
        });
        TableColumn<HistoryRecord, HistoryRecord> size = histCol("SIZE",
                (cell, h) -> cell.setGraphic(lbl(h.fileSize(), "mono", "muted")));
        TableColumn<HistoryRecord, HistoryRecord> state = histCol("TERMINAL STATE", (cell, h) -> {
            Label l = lbl(h.status().name(), h.status() == TransferStatus.COMPLETED ? "text-emerald" : "text-rose",
                    "small");
            l.setStyle("-fx-font-weight: bold;");
            cell.setGraphic(l);
        });
        TableColumn<HistoryRecord, HistoryRecord> date = histCol("DATE",
                (cell, h) -> cell.setGraphic(lbl(h.date(), "muted", "small")));

        addCol(table, dir, 0.08);
        addCol(table, file, 0.34);
        addCol(table, contact, 0.18);
        addCol(table, size, 0.12);
        addCol(table, state, 0.16);
        addCol(table, date, 0.12);

        VBox.setVgrow(table, Priority.ALWAYS); // <- stretch vertically
        VBox box = new VBox(16, head, table);
        box.setPadding(new Insets(24));
        return box;
    }

    private TableColumn<HistoryRecord, HistoryRecord> histCol(String title,
            java.util.function.BiConsumer<TableCell<HistoryRecord, HistoryRecord>, HistoryRecord> renderer) {
        TableColumn<HistoryRecord, HistoryRecord> c = new TableColumn<>(title);
        c.setCellValueFactory(cd -> new ReadOnlyObjectWrapper<>(cd.getValue()));
        c.setCellFactory(col -> new TableCell<>() {
            @Override
            protected void updateItem(HistoryRecord h, boolean empty) {
                super.updateItem(h, empty);
                if (empty || h == null) {
                    setGraphic(null);
                    return;
                }
                renderer.accept(this, h);
            }
        });
        return c;
    }

    // =========================================================== status bar
    private Node buildStatusBar() {
        HBox bar = new HBox(12);
        bar.getStyleClass().add("status-bar");
        bar.setAlignment(Pos.CENTER_LEFT);
        Circle dot = new Circle(3, Color.web("#34d399"));
        HBox pool = new HBox(6, dot, lbl("Thread Pool: 4 Active Workers", "text-soft", "small"));
        pool.setAlignment(Pos.CENTER_LEFT);
        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);
        bar.getChildren().addAll(pool,
                lbl("|", "muted", "small"),
                lbl("DB: SQLite " + config.getDatabasePath().getFileName(), "text-soft", "small"),
                sp,
                lbl("UI Thread:", "text-soft", "small"),
                lbl("Platform.runLater() OK", "mono", "text-emerald", "small"));
        return bar;
    }

    // ============================================== incoming transfer (F11)
    private void simulateIncoming() {
        Contact sender = contacts.isEmpty() ? null : contacts.get(0);
        if (sender == null)
            return;
        String file = "financial_audit_q3.xlsx";

        boolean accepted = showIncomingDialog(sender, file, "28.5 MB");
        if (accepted) {
            transfers.add(0, new TransferItem("trn-recv-" + System.currentTimeMillis(), Direction.RECEIVE,
                    sender.alias(), sender.fingerprint(), file, (long) (28.5 * 1048576), 0, 18.2));
            selectScreen("transfers");
        } else {
            addSimulatedHistory(new HistoryRecord(Direction.RECEIVE, sender.alias(), file, "28.5 MB",
                    TransferStatus.REJECTED, "Simulated - just now"));
        }
    }

    private boolean showIncomingDialog(Contact sender, String file, String size) {
        Stage d = new Stage();
        d.initOwner(stage);
        d.initModality(Modality.APPLICATION_MODAL);
        d.setTitle("Incoming Encrypted LAN Transfer");
        d.setResizable(false);
        boolean[] accepted = { false };

        StackPane tile = new StackPane(icon(I_WARN, "#fbbf24", 20));
        tile.getStyleClass().add("warn-tile");
        tile.setMinSize(40, 40);
        tile.setPrefSize(40, 40);
        tile.setMaxSize(40, 40);
        VBox titles = new VBox(2, lbl("Incoming Encrypted LAN Transfer", "dialog-title"),
                lbl("A peer has initiated a signed transfer request (F11).", "muted", "small"));
        HBox head = new HBox(12, tile, titles);
        head.setAlignment(Pos.TOP_LEFT);

        HBox sig = new HBox(6, icon(I_SHIELD, "#34d399", 14),
                lbl("Valid (Matches Known Contact)", "mono", "text-emerald", "small"));
        sig.setAlignment(Pos.CENTER_RIGHT);
        Region sigSp = new Region();
        HBox.setHgrow(sigSp, Priority.ALWAYS);
        HBox sigRow = new HBox(lbl("RSA Signature:", "muted", "small"), sigSp, sig);
        sigRow.setAlignment(Pos.CENTER_LEFT);
        sigRow.getStyleClass().add("divider");

        VBox details = card(
                kvRow("Sender:", sender.alias(), "text-slate"),
                kvRow("Host IP:", sender.host() + ":" + sender.port(), "text-soft"),
                kvRow("Requested File:", file, "text-indigo"),
                kvRow("File Size:", size, "text-slate"),
                sigRow);
        details.setSpacing(8);

        Label note = lbl("Chunks will be decrypted on-the-fly and written to temporary storage. "
                + "If all AEAD tags verify, the file is moved to your Downloads folder.", "text-soft", "small");
        note.setWrapText(true);

        Button reject = new Button("Reject (Send REJECT Frame)");
        reject.getStyleClass().addAll("btn", "btn-danger");
        reject.setOnAction(e -> d.close());
        Button accept = new Button("Accept & Decrypt");
        accept.getStyleClass().addAll("btn", "btn-success");
        accept.setOnAction(e -> {
            accepted[0] = true;
            d.close();
        });
        HBox buttons = new HBox(12, reject, accept);
        buttons.setAlignment(Pos.CENTER_RIGHT);

        VBox root = new VBox(16, head, details, note, buttons);
        root.getStyleClass().add("dialog-root");
        root.setPadding(new Insets(24));

        Scene s = new Scene(root, 520, 400);
        addCss(s);
        d.setScene(s);
        d.showAndWait();
        return accepted[0];
    }

    // ================================================ background simulation
    /**
     * Stand-in for the ExecutorService workers; ticks every 400 ms on the FX
     * thread.
     */
    private void startSimulation() {
        Timeline sim = new Timeline(new KeyFrame(Duration.millis(400), e -> {
            for (TransferItem t : List.copyOf(transfers)) {
                if (t.getStatus() != TransferStatus.IN_PROGRESS)
                    continue;
                double next = t.getBytesDone() + (1.2 + Math.random() * 0.8) * 1048576;
                if (next >= t.fileSize) {
                    t.setBytesDone(t.fileSize);
                    t.setStatus(TransferStatus.COMPLETED);
                    addSimulatedHistory(new HistoryRecord(t.direction, t.contactAlias, t.fileName,
                            fmtMb(t.fileSize) + " MB", TransferStatus.COMPLETED, "Simulated - just now"));
                } else {
                    t.setBytesDone(next);
                }
            }
        }));
        sim.setCycleCount(Animation.INDEFINITE);
        sim.play();
    }

    // ================================================================ helpers
    private static boolean isInFlight(TransferStatus s) {
        return s == TransferStatus.IN_PROGRESS || s == TransferStatus.AWAITING_ACCEPT || s == TransferStatus.PENDING;
    }

    private static String statusVariant(TransferStatus s) {
        return switch (s) {
            case COMPLETED -> "emerald";
            case CANCELLED, REJECTED, FAILED -> "rose";
            default -> "amber";
        };
    }

    private static void dirBadge(Label l, Direction d) {
        l.setText(d == Direction.SEND ? "SEND" : "RECV");
        setBadge(l, d == Direction.SEND ? "indigo" : "emerald");
    }

    private static void setBadge(Label l, String variant) {
        l.getStyleClass().setAll("label", "badge", "badge-" + variant);
    }

    private static Label badge(String text, String variant) {
        Label l = new Label(text);
        setBadge(l, variant);
        return l;
    }

    private static Label lbl(String text, String... styleClasses) {
        Label l = new Label(text);
        l.getStyleClass().addAll(styleClasses);
        return l;
    }

    private static long mb(double megabytes) {
        return (long) (megabytes * 1024 * 1024);
    }

    private static String fmtMb(double bytes) {
        return String.format(Locale.ROOT, "%.1f", bytes / 1048576.0);
    }

    /** Heroicons-style outline icon from an SVG path, scaled to {@code size} px. */
    private static Node icon(String path, String color, double size) {
        SVGPath p = new SVGPath();
        p.setContent(path);
        p.setFill(null);
        p.setStroke(Color.web(color));
        p.setStrokeWidth(2);
        p.setStrokeLineCap(StrokeLineCap.ROUND);
        p.setStrokeLineJoin(StrokeLineJoin.ROUND);
        double s = size / 24.0;
        p.setScaleX(s);
        p.setScaleY(s);
        StackPane box = new StackPane(p);
        box.setMinSize(size, size);
        box.setPrefSize(size, size);
        box.setMaxSize(size, size);
        return box;
    }

    public static void main(String[] args) {
        launch(args);
    }
}
