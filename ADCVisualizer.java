import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.util.Locale;

public class ADCVisualizer extends JFrame {

    private final JComboBox<String> adcCombo =
            new JComboBox<>(new String[]{"Flash ADC", "SAR ADC", "Sigma-Delta ADC"});

    private final JComboBox<Integer> bitsCombo =
            new JComboBox<>(new Integer[]{4, 8, 12, 16});

    private final JButton startButton = new JButton("Start / Animate");
    private final JButton resetButton = new JButton("Reset");

    private final JLabel levelsLabel = new JLabel("Levels: -");
    private final JLabel stepLabel = new JLabel("Step Size: -");
    private final JLabel errorLabel = new JLabel("Max Error: -");
    private final JLabel noiseLabel = new JLabel("RMS Noise: -");
    private final JLabel digitalLabel = new JLabel("Digital Output: -");

    private final JTextArea processArea = new JTextArea();

    private final WaveformPanel waveformPanel = new WaveformPanel();

    private double[] samples;
    private double[] quantized;
    private int[] codes;

    private int animationIndex = 0;
    private Timer timer;

    private static final int NUM_SAMPLES = 160;
    private static final double VMIN = 0.0;
    private static final double VMAX = 5.0;

    public ADCVisualizer() {
        setTitle("Interactive ADC Architecture & Quantization Visualizer");
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setSize(1050, 720);
        setLocationRelativeTo(null);

        buildUI();

        timer = new Timer(120, e -> {
            if (samples == null) return;

            animationIndex++;
            waveformPanel.setVisibleSamples(animationIndex);

            updateAnimationText();

            if (animationIndex >= NUM_SAMPLES) {
                timer.stop();
                startButton.setText("Restart Animation");
            }
        });
    }

    private void buildUI() {
        JPanel root = new JPanel(new BorderLayout(10, 10));
        root.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        setContentPane(root);

        // Top control panel
        JPanel controls = new JPanel(new FlowLayout(FlowLayout.LEFT, 12, 8));
        controls.setBorder(BorderFactory.createTitledBorder("Simulation Controls"));

        controls.add(new JLabel("ADC Type:"));
        controls.add(adcCombo);

        controls.add(new JLabel("Resolution:"));
        controls.add(bitsCombo);

        controls.add(startButton);
        controls.add(resetButton);

        root.add(controls, BorderLayout.NORTH);

        // Center waveform
        waveformPanel.setBorder(
                BorderFactory.createTitledBorder("Analog and Quantized Waveforms"));
        root.add(waveformPanel, BorderLayout.CENTER);

        // Right results panel
        JPanel right = new JPanel(new BorderLayout(8, 8));
        right.setPreferredSize(new Dimension(310, 0));

        JPanel results = new JPanel();
        results.setLayout(new BoxLayout(results, BoxLayout.Y_AXIS));
        results.setBorder(BorderFactory.createTitledBorder("Results"));

        Font resultFont = new Font("SansSerif", Font.PLAIN, 14);

        for (JLabel label : new JLabel[]{
                levelsLabel, stepLabel, errorLabel, noiseLabel, digitalLabel}) {
            label.setFont(resultFont);
            label.setBorder(BorderFactory.createEmptyBorder(8, 5, 8, 5));
            results.add(label);
        }

        right.add(results, BorderLayout.NORTH);

        processArea.setEditable(false);
        processArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));
        processArea.setLineWrap(true);
        processArea.setWrapStyleWord(true);
        processArea.setText(
                "Choose an ADC type and resolution,\n" +
                "then click Start / Animate.");
        right.add(new JScrollPane(processArea), BorderLayout.CENTER);

        root.add(right, BorderLayout.EAST);

        // Bottom explanation
        JLabel info = new JLabel(
                "Input range: 0-5 V | Signal: Sine wave | " +
                "Quantization: nearest available digital level");
        info.setBorder(BorderFactory.createEmptyBorder(5, 5, 2, 5));
        root.add(info, BorderLayout.SOUTH);

        startButton.addActionListener(e -> startSimulation());
        resetButton.addActionListener(e -> resetSimulation());

        adcCombo.addActionListener(e -> {
            if (samples != null) {
                runConversion();
                animationIndex = 0;
                waveformPanel.setVisibleSamples(0);
            }
        });

        bitsCombo.addActionListener(e -> {
            if (samples != null) {
                runConversion();
                animationIndex = 0;
                waveformPanel.setVisibleSamples(0);
            }
        });
    }

    private void startSimulation() {
        generateSignal();
        runConversion();

        animationIndex = 0;
        waveformPanel.setVisibleSamples(0);

        startButton.setText("Animating...");
        timer.start();
    }

    private void generateSignal() {
        samples = new double[NUM_SAMPLES];

        // 0-5 V sine wave:
        // 2.5 V offset + 2.3 V amplitude keeps it inside the range.
        for (int i = 0; i < NUM_SAMPLES; i++) {
            double angle = 2.0 * Math.PI * i / NUM_SAMPLES;
            samples[i] = 2.5 + 2.3 * Math.sin(angle);
        }
    }

    private void runConversion() {
        int bits = (Integer) bitsCombo.getSelectedItem();
        String adc = (String) adcCombo.getSelectedItem();

        quantized = new double[NUM_SAMPLES];
        codes = new int[NUM_SAMPLES];

        if ("Flash ADC".equals(adc)) {
            convertFlash(bits);
        } else if ("SAR ADC".equals(adc)) {
            convertSAR(bits);
        } else {
            convertSigmaDelta(bits);
        }

        updateResults(bits);
        waveformPanel.setData(samples, quantized);
        updateAnimationText();
    }

    private int levels(int bits) {
        return 1 << bits;
    }

    private double stepSize(int bits) {
        return (VMAX - VMIN) / levels(bits);
    }

    /**
     * Common nearest-level quantization.
     */
    private int nearestCode(double voltage, int bits) {
        int maxCode = levels(bits) - 1;
        double normalized = (voltage - VMIN) / (VMAX - VMIN);
        int code = (int) Math.round(normalized * maxCode);
        return Math.max(0, Math.min(maxCode, code));
    }

    private double codeToVoltage(int code, int bits) {
        int maxCode = levels(bits) - 1;
        return VMIN + ((double) code / maxCode) * (VMAX - VMIN);
    }

    /**
     * Simplified Flash ADC:
     * A real N-bit Flash ADC uses approximately 2^N - 1 comparators.
     * Here we count how many reference thresholds the input exceeds.
     */
    private void convertFlash(int bits) {
        int levelCount = levels(bits);
        int comparatorCount = levelCount - 1;

        for (int i = 0; i < NUM_SAMPLES; i++) {
            double normalized =
                    (samples[i] - VMIN) / (VMAX - VMIN);

            int code = (int) Math.floor(normalized * levelCount);
            code = Math.max(0, Math.min(levelCount - 1, code));

            codes[i] = code;
            quantized[i] = VMIN +
                    ((double) code / (levelCount - 1)) *
                    (VMAX - VMIN);
        }

        processArea.setText(
                "FLASH ADC\n\n" +
                "Conversion principle:\n" +
                "Parallel comparator bank\n" +
                "followed by encoder.\n\n" +
                "Resolution: " + bits + " bits\n" +
                "Levels: " + levelCount + "\n" +
                "Comparators: " + comparatorCount + "\n\n" +
                "All reference comparisons are\n" +
                "treated as parallel decisions.\n\n" +
                "Animation progressively reveals\n" +
                "the converted samples."
        );
    }

    /**
     * SAR ADC:
     * Tests each bit from MSB to LSB.
     */
    private void convertSAR(int bits) {
        for (int i = 0; i < NUM_SAMPLES; i++) {
            int result = 0;

            for (int bit = bits - 1; bit >= 0; bit--) {
                int trial = result | (1 << bit);
                double dacVoltage = codeToVoltage(trial, bits);

                if (samples[i] >= dacVoltage) {
                    result = trial;
                }
            }

            codes[i] = result;
            quantized[i] = codeToVoltage(result, bits);
        }

        processArea.setText(
                "SAR ADC\n\n" +
                "Conversion principle:\n" +
                "Successive approximation.\n\n" +
                "For every sample:\n" +
                "1. Test MSB\n" +
                "2. Generate DAC voltage\n" +
                "3. Compare Vin and DAC\n" +
                "4. Keep or clear the bit\n" +
                "5. Move to next bit\n\n" +
                "The animation shows the\n" +
                "bit-by-bit decision process."
        );
    }

    /**
     * Simplified educational Sigma-Delta model.
     * Oversamples each input value and averages a 1-bit feedback stream.
     */
    private void convertSigmaDelta(int bits) {
        int oversampling = 32;
        int maxCode = levels(bits) - 1;

        for (int i = 0; i < NUM_SAMPLES; i++) {
            double input = samples[i];
            double integrator = 0.0;
            int ones = 0;

            for (int k = 0; k < oversampling; k++) {
                double normalizedInput =
                        (input - VMIN) / (VMAX - VMIN);

                double feedback =
                        (ones > 0)
                                ? ((double) ones / k) : 0.0;

                integrator += normalizedInput - feedback;

                if (integrator >= 0) {
                    ones++;
                }
            }

            double average = (double) ones / oversampling;
            int code = (int) Math.round(average * maxCode);

            code = Math.max(0, Math.min(maxCode, code));

            codes[i] = code;
            quantized[i] = codeToVoltage(code, bits);
        }

        processArea.setText(
                "SIGMA-DELTA ADC\n\n" +
                "Simplified educational model.\n\n" +
                "Steps:\n" +
                "1. Oversampling\n" +
                "2. Integration\n" +
                "3. 1-bit quantization\n" +
                "4. Feedback\n" +
                "5. Digital averaging/filtering\n\n" +
                "Oversampling ratio: " +
                oversampling + "\n\n" +
                "This is a conceptual simulation,\n" +
                "not a hardware-accurate model."
        );
    }

    private void updateResults(int bits) {
        int levelCount = levels(bits);
        double delta = stepSize(bits);

        double maxError = 0.0;
        double sumSquaredError = 0.0;

        for (int i = 0; i < NUM_SAMPLES; i++) {
            double error = samples[i] - quantized[i];
            maxError = Math.max(maxError, Math.abs(error));
            sumSquaredError += error * error;
        }

        double rmsNoise =
                Math.sqrt(sumSquaredError / NUM_SAMPLES);

        int selected = NUM_SAMPLES / 2;
        String binary = String.format(
                Locale.US,
                "%" + bits + "s",
                Integer.toBinaryString(codes[selected])
        ).replace(' ', '0');

        levelsLabel.setText("Quantization Levels: " + levelCount);
        stepLabel.setText(String.format(
                Locale.US, "Step Size: %.8f V", delta));
        errorLabel.setText(String.format(
                Locale.US, "Maximum Error: %.8f V", maxError));
        noiseLabel.setText(String.format(
                Locale.US, "RMS Quantization Noise: %.8f V", rmsNoise));
        digitalLabel.setText(
                "<html>Digital Output: " + codes[selected] +
                "<br>Binary: " + binary + "</html>");
    }

    private void updateAnimationText() {
        if (samples == null || codes == null) return;

        String adc = (String) adcCombo.getSelectedItem();
        int bits = (Integer) bitsCombo.getSelectedItem();

        int index = Math.min(
                Math.max(animationIndex, 0), NUM_SAMPLES - 1);

        if ("SAR ADC".equals(adc)) {
            showSARStep(samples[index], bits);
        } else if ("Flash ADC".equals(adc)) {
            processArea.append(
                    "\n\nAnimated samples: " + animationIndex +
                    " / " + NUM_SAMPLES);
        } else {
            processArea.append(
                    "\n\nAnimated samples: " + animationIndex +
                    " / " + NUM_SAMPLES);
        }
    }

    private void showSARStep(double input, int bits) {
        StringBuilder sb = new StringBuilder();

        sb.append("SAR ADC - BIT-BY-BIT\n\n");
        sb.append(String.format(
                Locale.US, "Input Voltage: %.5f V\n\n", input));

        int result = 0;

        for (int bit = bits - 1; bit >= 0; bit--) {
            int trial = result | (1 << bit);
            double dac = codeToVoltage(trial, bits);

            boolean kept = input >= dac;

            sb.append("Bit ").append(bit)
              .append(": trial = ")
              .append(kept ? "1" : "0")
              .append(" | DAC = ")
              .append(String.format(Locale.US, "%.5f V", dac))
              .append(" | ")
              .append(kept ? "KEEP" : "CLEAR")
              .append("\n");

            if (kept) {
                result = trial;
            }
        }

        String binary = String.format(
                Locale.US,
                "%" + bits + "s",
                Integer.toBinaryString(result)
        ).replace(' ', '0');

        sb.append("\nFinal Code: ").append(result);
        sb.append("\nBinary: ").append(binary);
        sb.append("\n\nSamples animated: ")
          .append(animationIndex)
          .append(" / ")
          .append(NUM_SAMPLES);

        processArea.setText(sb.toString());
    }

    private void resetSimulation() {
        if (timer != null) timer.stop();

        samples = null;
        quantized = null;
        codes = null;

        animationIndex = 0;

        levelsLabel.setText("Quantization Levels: -");
        stepLabel.setText("Step Size: -");
        errorLabel.setText("Maximum Error: -");
        noiseLabel.setText("RMS Quantization Noise: -");
        digitalLabel.setText("Digital Output: -");

        processArea.setText(
                "Choose an ADC type and resolution,\n" +
                "then click Start / Animate."
        );

        waveformPanel.clear();
        startButton.setText("Start / Animate");
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            ADCVisualizer app = new ADCVisualizer();
            app.setVisible(true);
        });
    }

    /**
     * Custom drawing panel for analog and quantized waveforms.
     */
    private static class WaveformPanel extends JPanel {

        private double[] analog;
        private double[] digital;
        private int visibleSamples = 0;

        public void setData(double[] analog, double[] digital) {
            this.analog = analog;
            this.digital = digital;
            repaint();
        }

        public void setVisibleSamples(int count) {
            this.visibleSamples = count;
            repaint();
        }

        public void clear() {
            analog = null;
            digital = null;
            visibleSamples = 0;
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);

            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(
                    RenderingHints.KEY_ANTIALIASING,
                    RenderingHints.VALUE_ANTIALIAS_ON);

            int w = getWidth();
            int h = getHeight();

            int left = 55;
            int right = 20;
            int top = 35;
            int bottom = 45;

            int plotW = w - left - right;
            int plotH = h - top - bottom;

            // Background
            g2.setColor(new Color(248, 248, 248));
            g2.fillRect(left, top, plotW, plotH);

            // Grid
            g2.setColor(new Color(220, 220, 220));

            for (int i = 0; i <= 5; i++) {
                int y = voltageToY(i, top, plotH);
                g2.drawLine(left, y, left + plotW, y);
                g2.setColor(Color.DARK_GRAY);
                g2.drawString(i + " V", 15, y + 5);
                g2.setColor(new Color(220, 220, 220));
            }

            // Axis
            g2.setColor(Color.BLACK);
            g2.drawRect(left, top, plotW, plotH);

            if (analog == null) {
                g2.setFont(new Font("SansSerif", Font.PLAIN, 16));
                g2.drawString(
                        "Click Start / Animate to generate the signal",
                        left + 80, h / 2);
                g2.dispose();
                return;
            }

            int count = Math.min(
                    visibleSamples == 0 ? analog.length : visibleSamples,
                    analog.length);

            // Analog waveform
            g2.setColor(new Color(30, 100, 200));
            g2.setStroke(new BasicStroke(2.0f));

            for (int i = 1; i < count; i++) {
                int x1 = sampleToX(i - 1, left, plotW);
                int x2 = sampleToX(i, left, plotW);

                int y1 = voltageToY(analog[i - 1], top, plotH);
                int y2 = voltageToY(analog[i], top, plotH);

                g2.drawLine(x1, y1, x2, y2);
            }

            // Quantized waveform
            g2.setColor(new Color(200, 60, 60));
            g2.setStroke(new BasicStroke(2.0f));

            for (int i = 1; i < count; i++) {
                int x1 = sampleToX(i - 1, left, plotW);
                int x2 = sampleToX(i, left, plotW);

                int y1 = voltageToY(digital[i - 1], top, plotH);
                int y2 = voltageToY(digital[i], top, plotH);

                // Staircase approximation
                g2.drawLine(x1, y1, x2, y1);
                g2.drawLine(x2, y1, x2, y2);
            }

            // Sample points
            g2.setColor(new Color(30, 120, 60));

            for (int i = 0; i < count; i += 8) {
                int x = sampleToX(i, left, plotW);
                int y = voltageToY(analog[i], top, plotH);
                g2.fillOval(x - 3, y - 3, 6, 6);
            }

            // Legend
            g2.setColor(new Color(30, 100, 200));
            g2.drawString("Analog input", left + 15, 20);

            g2.setColor(new Color(200, 60, 60));
            g2.drawString("Quantized output", left + 120, 20);

            g2.setColor(new Color(30, 120, 60));
            g2.drawString("Samples", left + 260, 20);

            g2.dispose();
        }

        private int sampleToX(int sample, int left, int plotW) {
            return left + (int)
                    ((double) sample / (NUM_SAMPLES - 1) * plotW);
        }

        private int voltageToY(
                double voltage, int top, int plotH) {

            double normalized =
                    (voltage - VMIN) / (VMAX - VMIN);

            normalized = Math.max(0, Math.min(1, normalized));

            return top + plotH -
                    (int) (normalized * plotH);
        }
    }
}
//AC VISUALIZER USING JAVA 