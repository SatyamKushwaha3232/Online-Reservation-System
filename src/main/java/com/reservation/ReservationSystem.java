package com.reservation;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.*;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** Desktop train reservation application. */
public class ReservationSystem extends JFrame {
    // Keep application data out of the process working directory (which may be C:\\Windows\\System32).
    private static final Path DATA_DIRECTORY = Path.of(System.getProperty("user.home"), ".railconnect");
    private static final String DATABASE_URL = "jdbc:sqlite:" + DATA_DIRECTORY.resolve("reservation.db").toAbsolutePath();
    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ISO_LOCAL_DATE;
    private final Map<String, String> trains = new LinkedHashMap<>();

    private JTextField passengerField, trainNumberField, trainNameField, journeyDateField, sourceField, destinationField;
    private JComboBox<String> classBox;
    private JTextField pnrField;
    private JTextArea bookingDetails;
    private Reservation loadedReservation;

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            Database.initialize();
            new LoginFrame().setVisible(true);
        });
    }

    ReservationSystem() {
        super("RailConnect | Online Reservation System");
        trains.put("12001", "Shatabdi Express");
        trains.put("12301", "Rajdhani Express");
        trains.put("12951", "Mumbai Rajdhani");
        trains.put("12627", "Karnataka Express");

        setDefaultCloseOperation(EXIT_ON_CLOSE);
        setSize(780, 600);
        setLocationRelativeTo(null);
        setContentPane(createContent());
    }

    private JComponent createContent() {
        JTabbedPane tabs = new JTabbedPane();
        tabs.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 14));
        tabs.addTab("Book Ticket", createBookingPanel());
        tabs.addTab("Cancel Ticket", createCancellationPanel());
        return tabs;
    }

    private JPanel createBookingPanel() {
        JPanel panel = basePanel();
        panel.add(title("Book a journey"), constraints(0, 0, 2));
        passengerField = addField(panel, "Passenger name", 1);
        trainNumberField = addField(panel, "Train number", 2);
        trainNameField = addField(panel, "Train name", 3);
        trainNameField.setEditable(false);
        trainNameField.setBackground(new Color(238, 242, 247));
        trainNumberField.addActionListener(e -> populateTrainName());
        trainNumberField.addFocusListener(new java.awt.event.FocusAdapter() {
            @Override public void focusLost(java.awt.event.FocusEvent e) { populateTrainName(); }
        });
        classBox = new JComboBox<>(new String[]{"Select class", "First AC", "Second AC", "Third AC", "Sleeper", "Chair Car"});
        addComponent(panel, "Class type", classBox, 4);
        journeyDateField = addField(panel, "Date of journey (YYYY-MM-DD)", 5);
        sourceField = addField(panel, "Source station", 6);
        destinationField = addField(panel, "Destination station", 7);
        JButton book = primaryButton("Book ticket");
        book.addActionListener(e -> bookReservation());
        GridBagConstraints c = constraints(1, 8, 1); c.fill = GridBagConstraints.NONE; c.anchor = GridBagConstraints.LINE_END;
        panel.add(book, c);
        return panel;
    }

    private JPanel createCancellationPanel() {
        JPanel panel = basePanel();
        panel.add(title("Cancel a booking"), constraints(0, 0, 2));
        pnrField = new JTextField(18);
        addComponent(panel, "PNR number", pnrField, 1);
        JButton fetch = new JButton("Fetch booking");
        fetch.addActionListener(e -> fetchReservation());
        GridBagConstraints fetchConstraints = constraints(1, 2, 1); fetchConstraints.anchor = GridBagConstraints.LINE_END;
        panel.add(fetch, fetchConstraints);
        bookingDetails = new JTextArea(10, 42);
        bookingDetails.setEditable(false);
        bookingDetails.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));
        bookingDetails.setBorder(new EmptyBorder(8, 8, 8, 8));
        JScrollPane scroll = new JScrollPane(bookingDetails);
        GridBagConstraints details = constraints(0, 3, 2); details.fill = GridBagConstraints.BOTH; details.weighty = 1;
        panel.add(scroll, details);
        JButton cancel = new JButton("Confirm cancellation");
        cancel.setEnabled(true);
        cancel.addActionListener(e -> confirmCancellation());
        GridBagConstraints cancelConstraints = constraints(1, 4, 1); cancelConstraints.anchor = GridBagConstraints.LINE_END;
        panel.add(cancel, cancelConstraints);
        return panel;
    }

    private void populateTrainName() {
        String number = trainNumberField.getText().trim();
        trainNameField.setText(trains.getOrDefault(number, number.isEmpty() ? "" : "Train not found"));
    }

    private void bookReservation() {
        String passenger = passengerField.getText().trim();
        String trainNo = trainNumberField.getText().trim();
        String trainName = trainNameField.getText().trim();
        String classType = (String) classBox.getSelectedItem();
        String dateText = journeyDateField.getText().trim();
        String source = sourceField.getText().trim();
        String destination = destinationField.getText().trim();

        if (passenger.isEmpty() || trainNo.isEmpty() || dateText.isEmpty() || source.isEmpty() || destination.isEmpty()
                || "Select class".equals(classType)) {
            error("Please complete every required field."); return;
        }
        if (!trainNo.matches("\\d+")) { error("Train number must contain only digits."); return; }
        if (!trains.containsKey(trainNo)) { error("Choose a listed train number: " + String.join(", ", trains.keySet()) + "."); return; }
        if (source.equalsIgnoreCase(destination)) { error("Source and destination must be different."); return; }
        try {
            LocalDate date = LocalDate.parse(dateText, DATE_FORMAT);
            if (date.isBefore(LocalDate.now())) { error("Date of journey cannot be in the past."); return; }
        } catch (DateTimeParseException ex) { error("Use the date format YYYY-MM-DD."); return; }

        Reservation reservation = new Reservation(createPnr(), passenger, trainNo, trainName, classType, dateText, source, destination);
        try (Connection connection = Database.connect();
             PreparedStatement statement = connection.prepareStatement("INSERT INTO reservations(pnr, passenger_name, train_number, train_name, class_type, journey_date, source, destination) VALUES (?, ?, ?, ?, ?, ?, ?, ?)")) {
            statement.setString(1, reservation.pnr()); statement.setString(2, reservation.passenger());
            statement.setString(3, reservation.trainNumber()); statement.setString(4, reservation.trainName());
            statement.setString(5, reservation.classType()); statement.setString(6, reservation.journeyDate());
            statement.setString(7, reservation.source()); statement.setString(8, reservation.destination());
            statement.executeUpdate();
            JOptionPane.showMessageDialog(this, "Booking confirmed!\n\n" + reservation.display(), "Reservation confirmed", JOptionPane.INFORMATION_MESSAGE);
            clearBookingForm();
        } catch (SQLException ex) { error("Could not save the booking: " + ex.getMessage()); }
    }

    private void fetchReservation() {
        String pnr = pnrField.getText().trim().toUpperCase();
        if (pnr.isEmpty()) { error("Enter a PNR number first."); return; }
        try (Connection connection = Database.connect();
             PreparedStatement statement = connection.prepareStatement("SELECT * FROM reservations WHERE pnr = ?")) {
            statement.setString(1, pnr);
            try (ResultSet rs = statement.executeQuery()) {
                if (!rs.next()) { loadedReservation = null; bookingDetails.setText(""); error("No booking was found for that PNR."); return; }
                loadedReservation = new Reservation(rs.getString("pnr"), rs.getString("passenger_name"), rs.getString("train_number"), rs.getString("train_name"), rs.getString("class_type"), rs.getString("journey_date"), rs.getString("source"), rs.getString("destination"));
                bookingDetails.setText(loadedReservation.display());
            }
        } catch (SQLException ex) { error("Could not fetch the booking: " + ex.getMessage()); }
    }

    private void confirmCancellation() {
        if (loadedReservation == null) { error("Fetch a booking before cancelling it."); return; }
        int choice = JOptionPane.showConfirmDialog(this, "Cancel this booking?\n\n" + loadedReservation.display(), "Are you sure?", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
        if (choice != JOptionPane.YES_OPTION) return;
        try (Connection connection = Database.connect();
             PreparedStatement statement = connection.prepareStatement("DELETE FROM reservations WHERE pnr = ?")) {
            statement.setString(1, loadedReservation.pnr());
            if (statement.executeUpdate() == 1) {
                JOptionPane.showMessageDialog(this, "Booking " + loadedReservation.pnr() + " has been cancelled.", "Cancellation complete", JOptionPane.INFORMATION_MESSAGE);
                loadedReservation = null; pnrField.setText(""); bookingDetails.setText("");
            }
        } catch (SQLException ex) { error("Could not cancel the booking: " + ex.getMessage()); }
    }

    private String createPnr() { return "PNR" + UUID.randomUUID().toString().replace("-", "").substring(0, 9).toUpperCase(); }
    private void clearBookingForm() { passengerField.setText(""); trainNumberField.setText(""); trainNameField.setText(""); classBox.setSelectedIndex(0); journeyDateField.setText(""); sourceField.setText(""); destinationField.setText(""); }
    private void error(String message) { JOptionPane.showMessageDialog(this, message, "Check your input", JOptionPane.ERROR_MESSAGE); }
    private JPanel basePanel() { JPanel panel = new JPanel(new GridBagLayout()); panel.setBorder(new EmptyBorder(24, 50, 24, 50)); return panel; }
    private JLabel title(String text) { JLabel label = new JLabel(text); label.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 22)); return label; }
    private JTextField addField(JPanel panel, String label, int row) { JTextField field = new JTextField(26); addComponent(panel, label, field, row); return field; }
    private void addComponent(JPanel panel, String label, JComponent component, int row) { GridBagConstraints l = constraints(0, row, 1); l.anchor = GridBagConstraints.LINE_START; panel.add(new JLabel(label), l); GridBagConstraints f = constraints(1, row, 1); f.weightx = 1; f.fill = GridBagConstraints.HORIZONTAL; panel.add(component, f); }
    private GridBagConstraints constraints(int x, int y, int width) { GridBagConstraints c = new GridBagConstraints(); c.gridx = x; c.gridy = y; c.gridwidth = width; c.insets = new Insets(8, 8, 8, 8); c.anchor = GridBagConstraints.WEST; return c; }
    private JButton primaryButton(String text) { JButton button = new JButton(text); button.setBackground(new Color(35, 92, 163)); button.setForeground(Color.WHITE); button.setFocusPainted(false); return button; }

    private record Reservation(String pnr, String passenger, String trainNumber, String trainName, String classType, String journeyDate, String source, String destination) {
        String display() { return "PNR: " + pnr + "\nPassenger: " + passenger + "\nTrain: " + trainNumber + " - " + trainName + "\nClass: " + classType + "\nJourney date: " + journeyDate + "\nRoute: " + source + " → " + destination; }
    }

    static class Database {
        static Connection connect() throws SQLException { return DriverManager.getConnection(DATABASE_URL); }
        static void initialize() {
            try {
                Files.createDirectories(DATA_DIRECTORY);
            } catch (IOException ex) {
                JOptionPane.showMessageDialog(null, "Could not create the application data folder: " + ex.getMessage(), "Startup error", JOptionPane.ERROR_MESSAGE);
                System.exit(1);
            }
            try (Connection connection = connect(); Statement statement = connection.createStatement()) {
                statement.executeUpdate("CREATE TABLE IF NOT EXISTS users (username TEXT PRIMARY KEY, password TEXT NOT NULL)");
                statement.executeUpdate("CREATE TABLE IF NOT EXISTS reservations (pnr TEXT PRIMARY KEY, passenger_name TEXT NOT NULL, train_number TEXT NOT NULL, train_name TEXT NOT NULL, class_type TEXT NOT NULL, journey_date TEXT NOT NULL, source TEXT NOT NULL, destination TEXT NOT NULL)");
                try (PreparedStatement seed = connection.prepareStatement("INSERT OR IGNORE INTO users(username, password) VALUES (?, ?)")) { seed.setString(1, "admin"); seed.setString(2, "admin123"); seed.executeUpdate(); }
            } catch (SQLException ex) { JOptionPane.showMessageDialog(null, "Database setup failed: " + ex.getMessage(), "Startup error", JOptionPane.ERROR_MESSAGE); System.exit(1); }
        }
    }

    static class LoginFrame extends JFrame {
        private final JTextField username = new JTextField(18);
        private final JPasswordField password = new JPasswordField(18);
        LoginFrame() {
            super("RailConnect | Sign in"); setDefaultCloseOperation(EXIT_ON_CLOSE); setSize(430, 300); setLocationRelativeTo(null);
            JPanel panel = new JPanel(new GridBagLayout()); panel.setBorder(new EmptyBorder(28, 36, 28, 36));
            JLabel heading = new JLabel("RailConnect"); heading.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 26));
            GridBagConstraints h = new GridBagConstraints(); h.gridx = 0; h.gridy = 0; h.gridwidth = 2; h.insets = new Insets(8, 8, 22, 8); panel.add(heading, h);
            addLoginRow(panel, "Username", username, 1); addLoginRow(panel, "Password", password, 2);
            JButton login = new JButton("Sign in"); login.addActionListener(e -> authenticate()); GridBagConstraints b = new GridBagConstraints(); b.gridx = 1; b.gridy = 3; b.anchor = GridBagConstraints.LINE_END; b.insets = new Insets(16, 8, 8, 8); panel.add(login, b);
            JLabel hint = new JLabel("Demo: admin / admin123"); hint.setForeground(Color.GRAY); GridBagConstraints hintC = new GridBagConstraints(); hintC.gridx = 0; hintC.gridy = 4; hintC.gridwidth = 2; hintC.insets = new Insets(12, 8, 8, 8); panel.add(hint, hintC); setContentPane(panel); getRootPane().setDefaultButton(login);
        }
        private void addLoginRow(JPanel panel, String label, JComponent input, int row) { GridBagConstraints l = new GridBagConstraints(); l.gridx = 0; l.gridy = row; l.insets = new Insets(8, 8, 8, 8); l.anchor = GridBagConstraints.WEST; panel.add(new JLabel(label), l); GridBagConstraints i = new GridBagConstraints(); i.gridx = 1; i.gridy = row; i.insets = new Insets(8, 8, 8, 8); i.fill = GridBagConstraints.HORIZONTAL; i.weightx = 1; panel.add(input, i); }
        private void authenticate() {
            String user = username.getText().trim(); String pass = new String(password.getPassword());
            if (user.isEmpty() || pass.isEmpty()) { JOptionPane.showMessageDialog(this, "Enter both username and password.", "Access denied", JOptionPane.ERROR_MESSAGE); return; }
            try (Connection connection = Database.connect(); PreparedStatement statement = connection.prepareStatement("SELECT 1 FROM users WHERE username = ? AND password = ?")) {
                statement.setString(1, user); statement.setString(2, pass);
                try (ResultSet rs = statement.executeQuery()) { if (rs.next()) { dispose(); new ReservationSystem().setVisible(true); } else JOptionPane.showMessageDialog(this, "Invalid username or password.", "Access denied", JOptionPane.ERROR_MESSAGE); }
            } catch (SQLException ex) { JOptionPane.showMessageDialog(this, "Login failed: " + ex.getMessage(), "Error", JOptionPane.ERROR_MESSAGE); }
        }
    }
}
