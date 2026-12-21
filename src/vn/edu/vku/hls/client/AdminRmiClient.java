package vn.edu.vku.hls.client;

import vn.edu.vku.hls.model.ClientSessionInfo;
import vn.edu.vku.hls.model.ServerEvent;
import vn.edu.vku.hls.model.ServerStatus;
import vn.edu.vku.hls.model.VideoInfo;
import vn.edu.vku.hls.rmi.AdminCallback;
import vn.edu.vku.hls.rmi.StreamingControlRemote;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;
import java.rmi.Naming;
import java.rmi.RemoteException;
import java.rmi.server.UnicastRemoteObject;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Ứng dụng quản trị từ xa qua Java RMI + Callback (Bài 8) kết hợp tự tìm Server bằng UDP Multicast (Bài 6).
 */
public class AdminRmiClient extends JFrame {
    private final JTextField hostField = new JTextField("localhost", 14);
    private final JTextField portField = new JTextField("1099", 6);
    private final JButton discoverBtn = new JButton("Tự tìm Server (Multicast)");
    private final JButton connectBtn = new JButton("Kết nối RMI");
    private final JButton toggleStreamBtn = new JButton("Tạm dừng / Khôi phục");
    private final JButton convertBtn = new JButton("Convert Video trên Server");
    private final JButton deleteBtn = new JButton("Xóa Video đã chọn");

    private final JLabel statusLabel = new JLabel("Chưa kết nối");
    private final JLabel kpiLabel = new JLabel("Clients: 0 | Requests: 0 | Traffic: 0 KB | Videos: 0");

    private final DefaultTableModel clientModel = new DefaultTableModel(
            new String[]{"IP", "Port", "Method", "Đường dẫn gần nhất", "Status", "Requests", "Đã truyền (KB)", "Thời gian"}, 0);
    private final DefaultTableModel videoModel = new DefaultTableModel(
            new String[]{"ID", "Tiêu đề", "Trạng thái", "Thời lượng (s)", "HLS (MB)", "Lượt xem"}, 0);
    private final JTable videoTable = new JTable(videoModel);
    private final JTextArea logArea = new JTextArea();

    private StreamingControlRemote remote;
    private AdminCallbackImpl callbackObj;
    private String adminName = "AdminGUI-" + UUID.randomUUID().toString().substring(0, 4);
    private Timer refreshTimer;
    private boolean currentStreamingEnabled = true;

    public AdminRmiClient() {
        super("VKU HLS Admin Console — Java RMI & Callback");
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setSize(1080, 680);
        setLocationRelativeTo(null);

        // Thanh kết nối phía trên
        JPanel topBar = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 8));
        topBar.add(new JLabel("RMI Host:"));
        topBar.add(hostField);
        topBar.add(new JLabel("Port:"));
        topBar.add(portField);
        topBar.add(discoverBtn);
        topBar.add(connectBtn);
        topBar.add(statusLabel);

        JPanel controlBar = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 6));
        controlBar.add(toggleStreamBtn);
        controlBar.add(convertBtn);
        controlBar.add(deleteBtn);
        controlBar.add(kpiLabel);

        toggleStreamBtn.setEnabled(false);
        convertBtn.setEnabled(false);
        deleteBtn.setEnabled(false);

        JPanel northPanel = new JPanel(new GridLayout(2, 1));
        northPanel.add(topBar);
        northPanel.add(controlBar);
        add(northPanel, BorderLayout.NORTH);

        // Bảng client và bảng video
        JTable clientTable = new JTable(clientModel);
        JScrollPane clientScroll = new JScrollPane(clientTable);
        clientScroll.setBorder(BorderFactory.createTitledBorder("Danh sách Client HTTP đang kết nối"));

        JScrollPane videoScroll = new JScrollPane(videoTable);
        videoScroll.setBorder(BorderFactory.createTitledBorder("Kho Video HLS trên Server"));

        JSplitPane tablesSplit = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, clientScroll, videoScroll);
        tablesSplit.setResizeWeight(0.58);

        // Nhật ký Callback thời gian thực
        logArea.setEditable(false);
        logArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        logArea.setBackground(new Color(24, 24, 28));
        logArea.setForeground(new Color(210, 245, 220));
        JScrollPane logScroll = new JScrollPane(logArea);
        logScroll.setBorder(BorderFactory.createTitledBorder("Sự kiện đẩy về từ Server (RMI Callback thời gian thực)"));
        logScroll.setPreferredSize(new Dimension(1000, 190));

        JSplitPane mainSplit = new JSplitPane(JSplitPane.VERTICAL_SPLIT, tablesSplit, logScroll);
        mainSplit.setResizeWeight(0.68);
        add(mainSplit, BorderLayout.CENTER);

        // Sự kiện nút bấm
        discoverBtn.addActionListener(e -> discoverViaMulticast());
        connectBtn.addActionListener(e -> connectRmi());
        toggleStreamBtn.addActionListener(e -> toggleStreaming());
        convertBtn.addActionListener(e -> triggerConvert());
        deleteBtn.addActionListener(e -> deleteSelectedVideo());

        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                cleanup();
            }
        });

        refreshTimer = new Timer(2500, e -> refreshData());
    }

    private void discoverViaMulticast() {
        discoverBtn.setEnabled(false);
        appendLog("Đang dò tìm HLS Server qua UDP Multicast 239.1.1.1:4446...");
        new Thread(() -> {
            try {
                MulticastDiscoveryClient.DiscoveredServer found =
                        MulticastDiscoveryClient.discoverOnce("239.1.1.1", 4446, 4500);
                SwingUtilities.invokeLater(() -> {
                    discoverBtn.setEnabled(true);
                    if (found != null) {
                        hostField.setText(found.host);
                        portField.setText(String.valueOf(found.rmiPort));
                        appendLog("Tìm thấy Server: " + found);
                    } else {
                        appendLog("Không nhận được phản hồi Multicast sau 4.5 giây. Hãy kiểm tra Server đang chạy hoặc firewall.");
                    }
                });
            } catch (Exception ex) {
                SwingUtilities.invokeLater(() -> {
                    discoverBtn.setEnabled(true);
                    appendLog("Lỗi dò tìm Multicast: " + ex.getMessage());
                });
            }
        }).start();
    }

    private void connectRmi() {
        String host = hostField.getText().trim();
        String port = portField.getText().trim();
        String url = "rmi://" + host + ":" + port + "/HlsStreamingControl";
        try {
            cleanup();
            remote = (StreamingControlRemote) Naming.lookup(url);
            callbackObj = new AdminCallbackImpl(ev -> SwingUtilities.invokeLater(() -> appendLog(ev.toString())));
            remote.registerCallback(adminName, callbackObj);

            statusLabel.setText("Đã kết nối: " + url);
            statusLabel.setForeground(new Color(0, 128, 0));
            toggleStreamBtn.setEnabled(true);
            convertBtn.setEnabled(true);
            deleteBtn.setEnabled(true);
            appendLog("Kết nối Java RMI thành công và đã đăng ký Callback (" + adminName + ").");

            refreshData();
            refreshTimer.start();
        } catch (Exception ex) {
            statusLabel.setText("Kết nối thất bại");
            statusLabel.setForeground(Color.RED);
            appendLog("Lỗi kết nối RMI: " + ex.getMessage());
            JOptionPane.showMessageDialog(this, "Không thể kết nối RMI tới " + url + "\n" + ex.getMessage(),
                    "Lỗi RMI", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void refreshData() {
        if (remote == null) return;
        new Thread(() -> {
            try {
                ServerStatus st = remote.getServerStatus();
                List<ClientSessionInfo> clients = remote.getClients();
                List<VideoInfo> videos = remote.listVideos();

                SwingUtilities.invokeLater(() -> {
                    currentStreamingEnabled = st.isStreamingEnabled();
                    toggleStreamBtn.setText(currentStreamingEnabled ? "Tạm dừng Streaming" : "Khôi phục Streaming");
                    kpiLabel.setText(String.format(
                            "Trạng thái: %s | Active: %d | Req: %d | 304: %d | Traffic: %.1f KB | Videos: %d/%d",
                            currentStreamingEnabled ? "ONLINE" : "PAUSED",
                            st.getActiveClientCount(),
                            st.getTotalRequests(),
                            st.getTotalNotModifiedCount(),
                            st.getTotalBytesSent() / 1024.0,
                            st.getReadyVideoCount(),
                            st.getVideoCount()
                    ));

                    clientModel.setRowCount(0);
                    for (ClientSessionInfo c : clients) {
                        clientModel.addRow(new Object[]{
                                c.getIp(), c.getLastPort(), c.getLastMethod(), c.getLastPath(),
                                c.getLastStatusCode(), c.getRequestCount(),
                                String.format("%.1f", c.getBytesSent() / 1024.0), c.getLastSeenFormatted()
                        });
                    }

                    videoModel.setRowCount(0);
                    for (VideoInfo v : videos) {
                        videoModel.addRow(new Object[]{
                                v.getId(), v.getTitle(), v.getStatus(),
                                String.format("%.1f", v.getDurationSec()),
                                String.format("%.2f", v.getHlsSizeBytes() / (1024.0 * 1024.0)),
                                v.getViews()
                        });
                    }
                });
            } catch (Exception ex) {
                SwingUtilities.invokeLater(() -> appendLog("Mất liên lạc tạm thời với RMI Server: " + ex.getMessage()));
            }
        }).start();
    }

    private void toggleStreaming() {
        if (remote == null) return;
        try {
            remote.setStreamingEnabled(!currentStreamingEnabled);
            refreshData();
        } catch (RemoteException ex) {
            appendLog("Lỗi điều khiển Pause/Resume: " + ex.getMessage());
        }
    }

    private void triggerConvert() {
        if (remote == null) return;
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("Chọn file video trên máy chạy Server");
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            File f = chooser.getSelectedFile();
            String title = JOptionPane.showInputDialog(this, "Nhập tiêu đề hiển thị cho video:", f.getName());
            if (title == null) return;
            try {
                String res = remote.triggerConvertLocalFile(f.getAbsolutePath(), title);
                appendLog("Phản hồi convert từ Server: " + res);
                refreshData();
            } catch (RemoteException ex) {
                appendLog("Lỗi gọi convert từ xa: " + ex.getMessage());
            }
        }
    }

    private void deleteSelectedVideo() {
        if (remote == null) return;
        int row = videoTable.getSelectedRow();
        if (row < 0) {
            JOptionPane.showMessageDialog(this, "Vui lòng chọn một video trong bảng bên phải.");
            return;
        }
        String id = videoModel.getValueAt(row, 0).toString();
        int confirm = JOptionPane.showConfirmDialog(this, "Xóa video " + id + " khỏi Server?", "Xác nhận", JOptionPane.YES_NO_OPTION);
        if (confirm == JOptionPane.YES_OPTION) {
            try {
                boolean ok = remote.deleteVideo(id);
                appendLog(ok ? "Đã xóa video " + id : "Không xóa được video " + id);
                refreshData();
            } catch (RemoteException ex) {
                appendLog("Lỗi xóa video: " + ex.getMessage());
            }
        }
    }

    private void appendLog(String line) {
        logArea.append(line + "\n");
        logArea.setCaretPosition(logArea.getDocument().getLength());
    }

    private void cleanup() {
        if (refreshTimer != null) refreshTimer.stop();
        if (remote != null) {
            try { remote.unregisterCallback(adminName); } catch (Exception ignored) {}
            remote = null;
        }
        if (callbackObj != null) {
            try { UnicastRemoteObject.unexportObject(callbackObj, true); } catch (Exception ignored) {}
            callbackObj = null;
        }
    }

    private static final class AdminCallbackImpl extends UnicastRemoteObject implements AdminCallback {
        private static final long serialVersionUID = 1L;
        private final transient Consumer<ServerEvent> handler;

        AdminCallbackImpl(Consumer<ServerEvent> handler) throws RemoteException {
            super();
            this.handler = handler;
        }

        @Override
        public void onServerEvent(ServerEvent event) throws RemoteException {
            if (handler != null) handler.accept(event);
        }
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> new AdminRmiClient().setVisible(true));
    }
}
