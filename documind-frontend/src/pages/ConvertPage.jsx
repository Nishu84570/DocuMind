import ImageToPdf from "./ImageToPdf";
import "../styles/convert-premium.css";

export default function ConvertPage() {
  return (
    <div className="dm-convert-page">
      <header className="dm-convert-heading">
        <h1>Image to PDF</h1>
      </header>

      <ImageToPdf />
    </div>
  );
}