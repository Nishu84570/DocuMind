import DocumentTool from "./DocumentTool";
import "../styles/ai-studio-premium.css";

export default function AiStudioPage() {
    return (
        <div className="dm-ai-studio-page">
            <header className="dm-ai-studio-header">
                <h1 className="dm-ai-studio-title">
                    AI Studio
                </h1>
            </header>

            <DocumentTool key="analyze" mode="analyze" />
        </div>
    );
}