package org.example;

import java.io.*;
import java.net.*;

public class TestServeur {
    public static void main(String[] args) throws IOException {
        try (ServerSocket serveur = new ServerSocket(5000)) {
            System.out.println("Serveur en attente sur le port 5000...");
            Socket client = serveur.accept();
            BufferedReader in = new BufferedReader(
                    new InputStreamReader(client.getInputStream()));
            PrintWriter out = new PrintWriter(client.getOutputStream(), true);
            out.println("Echo : " + in.readLine());
        }
    }
}