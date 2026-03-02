package com.example.mdp;

import android.annotation.SuppressLint;
import android.app.ProgressDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import android.content.Intent;
import android.widget.Toast;
import android.util.Log;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.util.UUID;
import java.lang.ref.WeakReference;

public class BluetoothService {
    public static final UUID SPP_UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");
    private static final String TAG = "BluetoothServ";
    public static boolean BluetoothConnectionStatus = false;
    private static ConnectedThread myConnectedThread;
    private final BluetoothAdapter myBluetoothAdapter;
    public static BluetoothDevice myBluetoothDevice;
    private ConnectThread myConnectThread;
    private BluetoothDevice myDevice;
    private UUID deviceUUID;
    private static final Object CONNECTION_LOCK = new Object();
    private static BluetoothService instance;

    private final Context appContext;
    private WeakReference<Context> uiContextRef;
    ProgressDialog myProgressDialog;
    Intent connectionStatus;

    public BluetoothService(Context context) {
        this.myBluetoothAdapter = BluetoothAdapter.getDefaultAdapter();
        this.appContext = context.getApplicationContext();
        this.uiContextRef = new WeakReference<>(context);
    }

    public static BluetoothService getInstance(Context context) {
        synchronized (CONNECTION_LOCK) {
            if (instance == null) {
                instance = new BluetoothService(context);
            } else {
                instance.uiContextRef = new WeakReference<>(context);
            }
            return instance;
        }
    }

    /*
     * Class that initiates the bluetooth socket connection
     */
    private class ConnectThread extends Thread {
        private BluetoothSocket mySocket;

        public ConnectThread(BluetoothDevice device, UUID u) {
            myDevice = device;
            deviceUUID = u;
        }

        @SuppressLint("MissingPermission")
        public void run() {
            BluetoothSocket tmp = null;

            try {
                tmp = myDevice.createRfcommSocketToServiceRecord(deviceUUID);
            } catch (IOException ignored) {
            }

            mySocket = tmp;
            myBluetoothAdapter.cancelDiscovery();

            try {
                mySocket.connect();
                connected(mySocket, myDevice);
            } catch (IOException e) {
                Log.d(TAG, "RFCOMM secure connect failed, trying insecure fallback", e);
                // Fallback to insecure socket for devices that reject secure pairing for SPP
                try {
                    BluetoothSocket insecureSocket =
                            myDevice.createInsecureRfcommSocketToServiceRecord(deviceUUID);
                    mySocket = insecureSocket;
                    mySocket.connect();
                    connected(mySocket, myDevice);
                    return;
                } catch (IOException e2) {
                    Log.d(TAG, "RFCOMM insecure connect failed", e2);
                }
                try {
                    mySocket.close();
                } catch (IOException e1) {
                    e1.printStackTrace();
                }

                try {
                    Bluetooth mBluetoothActivity = (Bluetooth) getUiContext();
                    mBluetoothActivity.runOnUiThread(() -> Toast
                            .makeText(appContext, "Failed to connect to the device.", Toast.LENGTH_SHORT).show());
                } catch (Exception z) {
                    z.printStackTrace();
                }
                sendConnectionStatus("disconnected", myDevice);
            }

            try {
                myProgressDialog.dismiss();
            } catch (NullPointerException e) {
                e.printStackTrace();
            }
        }

        public void cancel() {
            try {
                mySocket.close();
            } catch (IOException ignored) {
            }
        }
    }

    /*
     * Starts the bluetooth connection with client
     */
    public void startClientThread(BluetoothDevice device, UUID uuid) {
        synchronized (CONNECTION_LOCK) {
            cancelConnectThread();
            cancelConnectedThread();
        }
        try {
            myBluetoothDevice = device;
            Context uiContext = getUiContext();
            if (uiContext != null) {
                myProgressDialog = ProgressDialog.show(uiContext, "Connecting Bluetooth", "Please Wait...", true);
            }
        } catch (Exception e) {
            Log.d(TAG, "Failed to connect!");
            e.printStackTrace();
        }

        myConnectThread = new ConnectThread(device, uuid);
        myConnectThread.start();
    }

    /*
     * @SuppressLint("MissingPermission")
     * public void fastConnect() {
     * Log.d(TAG, myBluetoothDevice.getName());
     * myConnectThread = new ConnectThread(myBluetoothDevice, myUUID);
     * myConnectThread.start();
     * }
     */

    private class ConnectedThread extends Thread {
        private final InputStream inStream;
        private final OutputStream outStream;
        private final BluetoothSocket socket;

        public ConnectedThread(BluetoothSocket socket) {
            this.socket = socket;
            connectionStatus = new Intent("ConnectionStatus");
            connectionStatus.putExtra("Status", "connected");
            connectionStatus.putExtra("Device", myDevice);
            LocalBroadcastManager.getInstance(appContext).sendBroadcast(connectionStatus);
            BluetoothConnectionStatus = true;

            InputStream tmpIn = null;
            OutputStream tmpOut = null;

            try {
                tmpIn = socket.getInputStream();
                tmpOut = socket.getOutputStream();
            } catch (IOException e) {
                e.printStackTrace();
            }

            inStream = tmpIn;
            outStream = tmpOut;
        }

        public void run() {
            byte[] buffer = new byte[1024];
            int bytes;
   
            while (true) {
                try {
                    bytes = inStream.read(buffer);
                    String incomingmessage = new String(buffer, 0, bytes);

                    Intent incomingMessageIntent = new Intent("incomingMessage");
                    incomingMessageIntent.putExtra("receivedMessage", incomingmessage);

                    LocalBroadcastManager.getInstance(appContext).sendBroadcast(incomingMessageIntent);
                } catch (IOException e) {
                    sendConnectionStatus("disconnected", myDevice);
                    break;
                }
            }
        }

        public void write(byte[] bytes) {
            try {
                outStream.write(bytes);
                Log.d(TAG, "I'm sending out messages");
            } catch (IOException e) {
                e.printStackTrace();
            }
        }

        public void cancel() {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
    }

    private void connected(BluetoothSocket mySocket, BluetoothDevice device) {
        myDevice = device;
        myConnectedThread = new ConnectedThread(mySocket);
        myConnectedThread.start();
    }

    public static void write(byte[] out) {
        if (myConnectedThread != null) {
            myConnectedThread.write(out);
        }
    }

    public static boolean sendMessage(String message) {
        if (BluetoothConnectionStatus == true && myConnectedThread != null) {
            byte[] bytes = message.getBytes(Charset.defaultCharset());
            BluetoothService.write(bytes);
            return true;
        }
        return false;
    }

    public void disconnect() {
        synchronized (CONNECTION_LOCK) {
            cancelConnectThread();
            cancelConnectedThread();
        }
        sendConnectionStatus("disconnected", myDevice);
    }

    private void cancelConnectThread() {
        if (myConnectThread != null) {
            myConnectThread.cancel();
            myConnectThread = null;
        }
    }

    private void cancelConnectedThread() {
        if (myConnectedThread != null) {
            myConnectedThread.cancel();
            myConnectedThread = null;
        }
        BluetoothConnectionStatus = false;
    }

    private void sendConnectionStatus(String status, BluetoothDevice device) {
        connectionStatus = new Intent("ConnectionStatus");
        connectionStatus.putExtra("Status", status);
        connectionStatus.putExtra("Device", device);
        LocalBroadcastManager.getInstance(appContext).sendBroadcast(connectionStatus);
        BluetoothConnectionStatus = "connected".equals(status);
    }

    private Context getUiContext() {
        return uiContextRef != null ? uiContextRef.get() : null;
    }
}
